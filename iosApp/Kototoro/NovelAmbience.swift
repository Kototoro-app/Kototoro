import AVFoundation
import Combine
import SwiftUI

enum NovelSound: String, CaseIterable, Codable {
    case rain, thunder, fire, waves

    var name: String {
        switch self {
        case .rain: String(localized: "雨声")
        case .thunder: String(localized: "远雷")
        case .fire: String(localized: "木柴")
        case .waves: String(localized: "海浪")
        }
    }
}

enum NovelSoundscape: String, CaseIterable, Codable {
    case rain, fireplace, sea

    var name: String {
        switch self {
        case .rain: String(localized: "雨夜")
        case .fireplace: String(localized: "壁炉")
        case .sea: String(localized: "海边")
        }
    }

    var levels: [NovelSound: Double] {
        switch self {
        case .rain: [.rain: 0.72, .thunder: 0.18]
        case .fireplace: [.fire: 0.74, .rain: 0.20]
        case .sea: [.waves: 0.72]
        }
    }
}

struct NovelAmbienceMix: Codable, Equatable {
    let scene: NovelSoundscape
    var levels: [NovelSound: Double]

    init(_ scene: NovelSoundscape) {
        self.scene = scene
        self.levels = scene.levels
    }
}

@MainActor
protocol NovelAmbienceOutput {
    func play(_ mix: NovelAmbienceMix, volume: Double) throws
    func stop()
}

/// The novel reader owns the players, not the quick panel. Only touch the shared session on explicit playback.
@MainActor
private final class NovelAmbienceLoops: NovelAmbienceOutput {
    private var players: [NovelSound: AVAudioPlayer] = [:]
    private var ownsSession = false

    func play(_ mix: NovelAmbienceMix, volume: Double) throws {
        if !ownsSession {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.ambient, mode: .default)
            try session.setActive(true)
            ownsSession = true
        }
        for track in NovelSound.allCases {
            let gain = Float((mix.levels[track] ?? 0) * volume)
            if gain == 0 {
                players.removeValue(forKey: track)?.stop()
                continue
            }
            if let player = players[track], player.isPlaying {
                player.setVolume(gain, fadeDuration: 0.12)
                continue
            }
            guard let url = Bundle.main.url(forResource: "ambience_\(track.rawValue)", withExtension: "wav") else {
                throw CocoaError(.fileNoSuchFile)
            }
            let player = try AVAudioPlayer(contentsOf: url)
            player.numberOfLoops = -1
            player.volume = 0
            guard player.play() else { throw CocoaError(.fileReadUnknown) }
            player.setVolume(gain, fadeDuration: 0.35)
            players[track] = player
        }
    }

    func stop() {
        players.values.forEach { $0.stop() }
        players.removeAll()
        guard ownsSession else { return }
        ownsSession = false
        let session = AVAudioSession.sharedInstance()
        // Never deactivate a session subsequently claimed by speech or video.
        if session.category == .ambient {
            try? session.setActive(false, options: .notifyOthersOnDeactivation)
        }
    }
}

@MainActor
final class NovelAmbience: ObservableObject {
    enum State { case off, playing, paused, failed }
    @Published private(set) var state: State = .off
    @Published private(set) var selection: NovelAmbienceMix?
    @Published private(set) var saved: NovelAmbienceMix?
    @Published private(set) var volume: Double
    @Published private(set) var speechActive = false
    private let defaults: UserDefaults
    private let key: String?
    private let output: any NovelAmbienceOutput
    private static let volumeKey = "novel.ambience.volume"
    @Published private var foreground = false
    var canRemember: Bool { key != nil }
    var canPlay: Bool { foreground && !speechActive }
    var isMuted: Bool { volume == 0 || selection?.levels.values.contains(where: { $0 > 0 }) != true }
    var playbackLabel: String {
        switch state {
        case .playing: isMuted ? String(localized: "已静音") : String(localized: "播放中")
        case .paused: String(localized: "已暂停")
        case .off: String(localized: "已停止")
        case .failed: String(localized: "播放失败")
        }
    }

    init(book: String?, defaults: UserDefaults = .standard, output: (any NovelAmbienceOutput)? = nil) {
        self.defaults = defaults
        self.output = output ?? NovelAmbienceLoops()
        key = book.map { "novel.ambience.book." + $0 }
        volume = Self.clamp(defaults.object(forKey: Self.volumeKey) as? Double ?? 0.35)
        if let key, let data = defaults.data(forKey: key),
           let mix = try? JSONDecoder().decode(NovelAmbienceMix.self, from: data),
           mix.levels.values.allSatisfy({ (0...1).contains($0) }) {
            saved = mix
        }
    }

    private static func clamp(_ value: Double) -> Double {
        value.isFinite ? min(1, max(0, value)) : 0
    }

    func choose(_ scene: NovelSoundscape) {
        guard canPlay else { return }
        if selection?.scene != scene { selection = NovelAmbienceMix(scene) }
        apply()
    }

    func resume() {
        guard canPlay else { return }
        if selection == nil { selection = saved }
        apply()
    }

    func changeVolume(_ gain: Double) {
        volume = Self.clamp(gain)
        if canRemember { defaults.set(volume, forKey: Self.volumeKey) }
        if state == .playing { apply() }
    }

    func change(_ track: NovelSound, level: Double) {
        guard var mix = selection else { return }
        mix.levels[track] = Self.clamp(level)
        selection = mix
        if state == .playing { apply() }
        else if saved != nil && state != .failed { remember(true) }
    }

    func remember(_ enabled: Bool) {
        guard let key else { return }
        if !enabled {
            saved = nil
            defaults.removeObject(forKey: key)
        } else if let selection, let data = try? JSONEncoder().encode(selection) {
            saved = selection
            defaults.set(data, forKey: key)
        }
    }

    private func apply() {
        guard canPlay, let selection else { return }
        do {
            try output.play(selection, volume: volume)
            state = .playing
            if saved != nil { remember(true) }
        } catch {
            output.stop()
            state = .failed
        }
    }

    func setForeground(_ active: Bool) {
        guard foreground != active else { return }
        foreground = active
        if !active { pause() }
    }

    func setSpeechActive(_ active: Bool) {
        guard speechActive != active else { return }
        speechActive = active
        if active { pause() }
    }

    func pause() {
        guard state == .playing else { return }
        output.stop()
        state = .paused
    }

    func stop() {
        output.stop()
        state = .off
    }
}

struct NovelAmbienceEntry: View {
    @ObservedObject var ambience: NovelAmbience
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            HStack {
                Label("阅读氛围", systemImage: "waveform")
                Spacer()
                if ambience.state == .playing, let scene = ambience.selection?.scene {
                    Text(scene.name + " · " + ambience.playbackLabel).font(.subheadline).foregroundStyle(.tint)
                }
                Image(systemName: "chevron.forward").font(.caption).foregroundStyle(.secondary)
            }
            .padding(.horizontal, 14).frame(minHeight: 48)
            .background(Color.accentColor.opacity(0.10), in: RoundedRectangle(cornerRadius: AppShape.card))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityIdentifier("novel.ambience.open")
    }
}

struct NovelAmbienceControls: View {
    @ObservedObject var ambience: NovelAmbience
    @State private var mixing = false
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if ambience.speechActive {
                Text("朗读结束后可手动继续播放氛围音。").font(.footnote).foregroundStyle(.secondary)
            }
            if ambience.selection == nil, let saved = ambience.saved {
                HStack {
                    Text("上次使用：\(saved.scene.name)").font(.subheadline)
                    Spacer()
                    resumeButton
                }
            }
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8),
                                    count: typeSize.isAccessibilitySize ? 1 : 3), spacing: 8) {
                ForEach(NovelSoundscape.allCases, id: \.self) { scene in
                    sceneCard(scene)
                }
            }
            if let selected = ambience.selection {
                HStack {
                    Text(selected.scene.name + " · " + ambience.playbackLabel).font(.headline)
                    Spacer()
                    if ambience.state == .playing {
                        Button("停止") { ambience.stop() }
                            .buttonStyle(.borderedProminent).accessibilityIdentifier("novel.ambience.stop")
                    } else {
                        resumeButton
                    }
                }
            }
            if ambience.state == .failed {
                Text("无法播放氛围音，请重试。").font(.footnote).foregroundStyle(.red)
            }
            volumeRow(String(localized: "总音量"), value: Binding(
                get: { ambience.volume }, set: { ambience.changeVolume($0) }), id: "volume")
            if ambience.canRemember {
                Toggle(isOn: Binding(get: { ambience.saved != nil }, set: { ambience.remember($0) })) {
                    Text("为这本书记住")
                    Text("下次只提示继续，不自动播放。").font(.caption)
                }.disabled(ambience.selection == nil && ambience.saved == nil)
                    .accessibilityIdentifier("novel.ambience.remember")
            }
            if ambience.selection != nil {
                Divider()
                DisclosureGroup("自定义混音", isExpanded: $mixing) {
                    ForEach(NovelSound.allCases, id: \.self) { track in
                        volumeRow(track.name, value: Binding(
                            get: { ambience.selection?.levels[track] ?? 0 },
                            set: { ambience.change(track, level: $0) }), id: track.rawValue)
                    }
                }
            }
        }.padding(16)
    }

    private var resumeButton: some View {
        Button("继续播放") { ambience.resume() }.buttonStyle(.borderedProminent)
            .disabled(!ambience.canPlay).accessibilityIdentifier("novel.ambience.resume")
    }

    private func volumeRow(_ title: String, value: Binding<Double>, id: String) -> some View {
        HStack {
            Text(title).font(.subheadline)
            Slider(value: value, in: 0...1, step: 0.01)
                .accessibilityLabel(title).accessibilityIdentifier("novel.ambience.level." + id)
            Text(value.wrappedValue, format: .percent.precision(.fractionLength(0)))
                .font(.caption.monospacedDigit()).frame(minWidth: 38, alignment: .trailing)
        }.frame(minHeight: 40)
    }

    private func sceneCard(_ scene: NovelSoundscape) -> some View {
        let selected = ambience.selection?.scene == scene
        let symbol = switch scene {
        case .rain: "cloud.moon.rain.fill"
        case .fireplace: "flame.fill"
        case .sea: "water.waves"
        }
        let color: Color = switch scene {
        case .rain: .indigo
        case .fireplace: .orange
        case .sea: .teal
        }
        return Button { ambience.choose(scene) } label: {
            VStack(alignment: .leading, spacing: 6) {
                Image(systemName: symbol).font(.title2).foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 42)
                    .background(color.gradient, in: RoundedRectangle(cornerRadius: AppShape.thumbnail))
                Text(scene.name).font(.subheadline.bold())
                Text(NovelSound.allCases.filter { scene.levels[$0] != nil }.map(\.name).joined(separator: " · "))
                    .font(.caption2).foregroundStyle(.secondary)
            }.padding(6).frame(maxHeight: .infinity, alignment: .top)
                .background(Color.accentColor.opacity(selected ? 0.16 : 0.04),
                            in: RoundedRectangle(cornerRadius: AppShape.cover))
                .overlay(RoundedRectangle(cornerRadius: AppShape.cover)
                    .stroke(selected ? Color.accentColor : .clear, lineWidth: 2))
        }
        .buttonStyle(.plain).disabled(!ambience.canPlay)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("novel.ambience.scene." + scene.rawValue)
    }
}

/// Interruption end, headphones returning, and foreground transitions must never start audio.
struct NovelAmbienceLifecycle: ViewModifier {
    let speech: Published<Bool>.Publisher
    let ambience: NovelAmbience
    @Environment(\.scenePhase) private var phase

    func body(content: Content) -> some View {
        content
            .onAppear { ambience.setForeground(phase == .active) }
            .onChange(of: phase) { _, next in ambience.setForeground(next == .active) }
            .onReceive(speech) { ambience.setSpeechActive($0) }
            .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)
                .receive(on: RunLoop.main)) { notification in
                if let type = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                   type == AVAudioSession.InterruptionType.began.rawValue { ambience.pause() }
            }
            .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)
                .receive(on: RunLoop.main)) { notification in
                if let reason = notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
                   reason == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue { ambience.pause() }
            }
            .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.mediaServicesWereResetNotification)
                .receive(on: RunLoop.main)) { _ in ambience.pause() }
            .onDisappear {
                ambience.setForeground(false)
                ambience.stop()
            }
    }
}
