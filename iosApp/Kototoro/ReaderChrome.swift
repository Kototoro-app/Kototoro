import SwiftUI

// The controls the manga and novel readers share: what is being translated on the leading side, the reader's own
// buttons on the trailing side, in one row above the progress bar.

/// Work in progress over a page, such as a translation. One line is a capsule; a long error grows into a card.
struct ReaderStatusPill: View {
    let text: String

    var body: some View {
        Label(text, systemImage: "translate")
            .font(.footnote.weight(.medium))
            .padding(.horizontal, 14).padding(.vertical, 10)
            .frame(minHeight: 44)
            .readerGlass(in: .rect(cornerRadius: AppShape.card, style: .continuous), interactive: false)
            // The page under it still turns and zooms.
            .allowsHitTesting(false)
    }
}

/// The row above the progress bar. A status too long to sit beside the buttons goes above them.
struct ReaderControlRow<Actions: View>: View {
    let status: String?
    let statusIdentifier: String
    @ViewBuilder let actions: () -> Actions

    var body: some View {
        if let status {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 12) {
                    ReaderStatusPill(text: status).lineLimit(1).fixedSize()
                        .accessibilityIdentifier(statusIdentifier)
                    Spacer(minLength: 0)
                    actions()
                }
                VStack(alignment: .trailing, spacing: 12) {
                    ReaderStatusPill(text: status).lineLimit(6)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityIdentifier(statusIdentifier)
                    actions()
                }
            }
        } else {
            HStack(spacing: 0) {
                Spacer(minLength: 0)
                actions()
            }
        }
    }
}

/// One of the reader's own buttons. Only a switched-on one takes the accent, so the colour reads as its state.
struct ReaderActionButton: View {
    let symbol: String
    let active: Bool
    let action: () -> Void
    private let diameter: CGFloat = 44

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol)
                .frame(width: diameter, height: diameter)
                .foregroundStyle(active ? Color.white : Color.primary)
                .background {
                    if active { Circle().fill(Color.accentColor).padding(3) }
                }
                .contentShape(.rect)
                .contentShape(.hoverEffect, .circle)
                .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
    }
}

extension View {
    /// Joins a row of `ReaderActionButton`s in one piece of glass.
    func readerActionBar() -> some View {
        readerGlass(in: .capsule)
    }

    /// The glass of a control over a page, with a plate of the interface's own background colour under its symbols.
    /// Glass alone takes the brightness of the page, so in dark mode white symbols stood on a light gray over a white
    /// page (2.1:1). The plate darkens it there, and lightens it in light mode over a black page.
    func readerGlass(in shape: some Shape, interactive: Bool = true) -> some View {
        background(ReaderPlate.color, in: shape)
            .glassEffect(interactive ? .regular.interactive() : .regular, in: shape)
    }
}

/// The plate under the readers' controls; the video player uses the same strength in black.
enum ReaderPlate {
    static let opacity = 0.45
    static var color: Color { Color(uiColor: .systemBackground).opacity(opacity) }
}

/// A round reader button, such as the next chapter's: the symbol alone on the readers' glass.
struct ReaderCircleButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        Face(configuration: configuration)
    }

    private struct Face: View {
        let configuration: Configuration
        @Environment(\.isEnabled) private var isEnabled

        var body: some View {
            configuration.label
                .labelStyle(.iconOnly)
                .font(.body.weight(.medium))
                .foregroundStyle(.primary)
                .opacity(isEnabled ? 1 : 0.35)
                .frame(width: 44, height: 44)
                .contentShape(.circle)
                .contentShape(.hoverEffect, .circle)
                .hoverEffect(.highlight)
                .readerGlass(in: .circle)
        }
    }
}
