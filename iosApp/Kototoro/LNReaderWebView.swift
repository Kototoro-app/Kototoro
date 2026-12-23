import Foundation
import KototoroShared
import UIKit
import WebKit

/// The WKWebView side of an LNReader plugin's `fetchViaWebview`: an invisible view kept in the window so the page's
/// scripts run at full speed, loaded with the plugin request's User-Agent and only the cookies that plugin's requests
/// to the page carry. Each render gets its own non-persistent website data store, so no page sees the cookies,
/// storage or cache of the app's other web views or of another plugin.
@MainActor
final class LNReaderWebRenderer: NSObject, IosLNReaderWebRenderer {
    static let shared = LNReaderWebRenderer()
    private var sessions: [UUID: LNReaderRenderSession] = [:]

    nonisolated func render(url: String, waitForSelector: String?, timeoutMillis: Int64, settleMillis: Int64,
                            userAgent: String?, cookies: [String],
                            completion: @escaping (String?, [String]) -> Void) -> (() -> Void)? {
        let id = UUID()
        let flag = CancellationFlag()
        Task { @MainActor in
            guard !flag.isCancelled else {
                completion(nil, [])
                return
            }
            guard let target = URL(string: url),
                  ["http", "https"].contains(target.scheme?.lowercased() ?? "") else {
                completion(nil, [])
                return
            }
            let session = LNReaderRenderSession(
                url: target, waitForSelector: waitForSelector, timeoutMillis: timeoutMillis,
                settleMillis: settleMillis, userAgent: userAgent, cookieLines: cookies
            ) { [weak self] html, setCookies in
                self?.sessions.removeValue(forKey: id)
                completion(html, setCookies)
            }
            sessions[id] = session
            session.start()
        }
        return { [weak self] in
            flag.cancel()
            Task { @MainActor in
                self?.sessions.removeValue(forKey: id)?.cancel()
            }
        }
    }
}

private final class CancellationFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var cancelled = false

    var isCancelled: Bool {
        lock.lock()
        defer { lock.unlock() }
        return cancelled
    }

    func cancel() {
        lock.lock()
        cancelled = true
        lock.unlock()
    }
}

/// One page render: waits for navigation (and the plugin's ready selector), then reads the HTML and the cookies the
/// page set. Bounded by the plugin's timeout; always completes exactly once.
@MainActor
private final class LNReaderRenderSession: NSObject, WKNavigationDelegate {
    private let url: URL
    private let waitForSelector: String?
    private let timeoutMillis: Int64
    private let settleMillis: Int64
    private let userAgent: String?
    private let cookieLines: [String]
    private let completion: (String?, [String]) -> Void
    private var webView: WKWebView?
    private var timeoutTask: Task<Void, Never>?
    private var finished = false
    private var didFinishNavigation = false
    private var deadline = ContinuousClock.now

    init(url: URL, waitForSelector: String?, timeoutMillis: Int64, settleMillis: Int64,
         userAgent: String?, cookieLines: [String], completion: @escaping (String?, [String]) -> Void) {
        self.url = url
        self.waitForSelector = waitForSelector
        self.timeoutMillis = max(1000, min(timeoutMillis, 25_000))
        self.settleMillis = max(0, min(settleMillis, 5000))
        self.userAgent = userAgent
        self.cookieLines = cookieLines
        self.completion = completion
    }

    func start() {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        if let ua = userAgent, ua.contains("iPhone") || ua.contains("iPad") || ua.contains("Android") {
            configuration.defaultWebpagePreferences.preferredContentMode = .mobile
        }
        let view = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: configuration)
        webView = view
        view.navigationDelegate = self
        view.customUserAgent = userAgent
        view.alpha = 0.01
        view.isUserInteractionEnabled = false
        view.accessibilityElementsHidden = true
        UIApplication.shared.foregroundWindow?.insertSubview(view, at: 0)
        deadline = ContinuousClock.now + .milliseconds(Int(timeoutMillis))

        timeoutTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .milliseconds(Int(timeoutMillis)))
            guard let self, !self.finished, !Task.isCancelled else { return }
            if let view = self.webView, self.didFinishNavigation {
                await self.capture(view)
            } else {
                self.complete(nil)
            }
        }
        Task { @MainActor [weak self] in
            guard let self, let view = self.webView else { return }
            let store = view.configuration.websiteDataStore.httpCookieStore
            // The fresh store starts empty: copy in the plugin's cookies for this page (the runtime picked them).
            for line in self.cookieLines {
                for cookie in HTTPCookie.cookies(withResponseHeaderFields: ["Set-Cookie": line], for: self.url) {
                    await store.setCookie(cookie)
                }
            }
            guard !self.finished else { return }
            view.load(URLRequest(url: self.url))
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard !finished, !didFinishNavigation else { return }
        didFinishNavigation = true
        guard let selector = waitForSelector?.trimmingCharacters(in: .whitespacesAndNewlines), !selector.isEmpty else {
            finishAfterSettle(webView)
            return
        }
        poll(selector, in: webView)
    }

    func cancel() {
        complete(nil)
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        if (error as NSError).code != NSURLErrorCancelled { complete(nil) }
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        if (error as NSError).code != NSURLErrorCancelled { complete(nil) }
    }

    private func poll(_ selector: String, in view: WKWebView) {
        guard !finished else { return }
        let escaped = String(data: try! JSONSerialization.data(withJSONObject: [selector]), encoding: .utf8)!
        let script = "document.querySelector(\(escaped)[0]) !== null"
        view.evaluateJavaScript(script) { [weak self, weak view] value, _ in
            Task { @MainActor in
                guard let self, let view, !self.finished else { return }
                if (value as? Bool) == true {
                    self.finishAfterSettle(view)
                } else if ContinuousClock.now < self.deadline {
                    try? await Task.sleep(for: .milliseconds(150))
                    self.poll(selector, in: view)
                } else {
                    await self.capture(view)
                }
            }
        }
    }

    private func finishAfterSettle(_ view: WKWebView) {
        Task { @MainActor [weak self] in
            if let self, self.settleMillis > 0 {
                try? await Task.sleep(for: .milliseconds(Int(self.settleMillis)))
            }
            guard let self, !self.finished, !Task.isCancelled else { return }
            await self.capture(view)
        }
    }

    private func capture(_ view: WKWebView) async {
        guard !finished else { return }
        let html = (try? await view.evaluateJavaScript(
            "document.documentElement ? document.documentElement.outerHTML : ''"
        )) as? String
        let cookies = await view.configuration.websiteDataStore.httpCookieStore.allCookies()
            .filter { ExtensionWebKit.matches($0, url) }
            .map(BrowserPage.setCookieLine)
        complete(html, cookies)
    }

    private func complete(_ html: String?, _ cookies: [String] = []) {
        guard !finished else { return }
        finished = true
        timeoutTask?.cancel()
        webView?.stopLoading()
        webView?.navigationDelegate = nil
        webView?.removeFromSuperview()
        webView = nil
        completion(html, cookies)
    }
}
