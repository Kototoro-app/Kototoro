import KototoroShared
import SwiftUI

/// IDs are scoped to provider and entity type; a character, a staff member and a work can share the same number.
struct TrackingEntitySelection: Identifiable, Hashable {
    let person: IosTrackingPerson
    let origin: IosTrackingItem
    let tracking: IosTracking
    let character: Bool

    var id: String {
        let remote = Int64(person.id).flatMap { $0 > 0 ? String($0) : nil }
        return "\(origin.service):\(character ? "character" : "person"):" +
            (remote ?? "seed:\(person.url ?? ""):\(person.name)")
    }

    static func == (lhs: Self, rhs: Self) -> Bool { lhs.id == rhs.id }
    func hash(into hasher: inout Hasher) { hasher.combine(id) }
}

private struct TrackingEntityWorkCredit: Identifiable {
    let value: IosTrackingRelated
    var id: String { TrackingEntityTrail.workID(value.item) }
}

struct TrackingEntityTrail: Equatable {
    var profiles: Set<String> = []
    var works: Set<String> = []

    static func workID(_ item: IosTrackingItem) -> String { "\(item.mediaKind):\(item.key)" }

    func permitsProfile(_ id: String) -> Bool { profiles.count < 6 && !profiles.contains(id) }
    func permitsWork(_ id: String) -> Bool { works.count < 6 && !works.contains(id) }
}

private struct TrackingEntityTrailKey: EnvironmentKey {
    static let defaultValue = TrackingEntityTrail()
}

extension EnvironmentValues {
    var trackingEntityTrail: TrackingEntityTrail {
        get { self[TrackingEntityTrailKey.self] }
        set { self[TrackingEntityTrailKey.self] = newValue }
    }
}

struct TrackingEntityProfilePage: View {
    let selection: TrackingEntitySelection
    @Environment(\.trackingEntityTrail) private var inboundTrail
    @State private var profile: IosTrackingEntityProfile?
    @State private var loading = true
    @State private var failed = false
    @State private var retry = 0
    @State private var completedRetry: Int?
    @State private var loadToken: UUID?
    @State private var relatedPerson: TrackingEntitySelection?
    @State private var relatedWork: TrackingPreviewSelection?

    private var trail: TrackingEntityTrail {
        var result = inboundTrail
        result.profiles.insert(selection.id)
        result.works.insert(TrackingEntityTrail.workID(selection.origin))
        return result
    }

    private var name: String { profile?.identity.name ?? selection.person.name }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: AppSpacing.section) {
                header
                if let bio = profile?.biography, !bio.isEmpty {
                    VStack(alignment: .leading, spacing: 9) {
                        Text("简介").font(.sectionTitle)
                        Text(bio).font(.body).textSelection(.enabled)
                    }
                }
                let people = relatedPeople
                if !people.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        if selection.character { Text("配音演员").font(.sectionTitle) }
                        else { Text("配音角色").font(.sectionTitle) }
                        ForEach(people) { entity in
                            if trail.permitsProfile(entity.id) {
                                Button { relatedPerson = entity } label: {
                                    relationshipRow(entity.person, opens: true)
                                }
                                .buttonStyle(.plain)
                            } else {
                                relationshipRow(entity.person, opens: false)
                            }
                        }
                    }
                }
                if let profile, !profile.works.isEmpty || !profile.externalWorks.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        if selection.character { Text("登场作品").font(.sectionTitle) }
                        else { Text("参与作品").font(.sectionTitle) }
                        ForEach(profile.works.map { TrackingEntityWorkCredit(value: $0) }) { row in
                            let credit = row.value
                            if trail.permitsWork(TrackingEntityTrail.workID(credit.item)) {
                                Button {
                                    relatedWork = TrackingPreviewSelection(item: credit.item, tracking: selection.tracking)
                                } label: { workRow(credit, opens: true) }
                                    .buttonStyle(.plain)
                            } else {
                                workRow(credit, opens: false)
                            }
                        }
                        ForEach(profile.externalWorks, id: \.id) { credit in
                            if let url = Self.originalURL(credit.url) {
                                Link(destination: url) {
                                    row(name: credit.title, subtitle: credit.role, opens: false) {
                                        Image(systemName: "arrow.up.right.square").foregroundStyle(.secondary)
                                            .frame(width: 36, height: 44)
                                    }
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                if loading {
                    ProgressView().frame(maxWidth: .infinity)
                } else if failed {
                    HStack {
                        Text("部分资料暂不可用").foregroundStyle(.secondary)
                        Spacer()
                        Button("重试") { retry += 1 }
                    }
                    .font(.subheadline)
                }
                if let url = Self.originalURL(profile?.identity.url) ?? Self.originalURL(selection.person.url) {
                    Link(destination: url) {
                        Label("在原站查看", systemImage: "arrow.up.right.square")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.bordered)
                }
            }
            .padding(20)
            .frame(maxWidth: 660)
            .frame(maxWidth: .infinity)
        }
        .navigationTitle(name)
        .navigationBarTitleDisplayMode(.inline)
        .task(id: retry) { await load() }
        .navigationDestination(item: $relatedPerson) { entity in
            TrackingEntityProfilePage(selection: entity).environment(\.trackingEntityTrail, trail)
        }
        .navigationDestination(item: $relatedWork) { work in
            SourceDetailsView(trackingItem: work.item, tracking: work.tracking).environment(\.trackingEntityTrail, trail)
        }
    }

    private var header: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .center, spacing: 16) {
                portrait(profile?.identity.image ?? selection.person.image, size: 92)
                identityText
            }
            VStack(alignment: .leading, spacing: 14) {
                portrait(profile?.identity.image ?? selection.person.image, size: 92)
                identityText
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(16)
        .background(Color.accentColor.opacity(0.08), in: .rect(cornerRadius: AppShape.card))
    }

    private var identityText: some View {
        VStack(alignment: .leading, spacing: 6) {
            let providerName = selection.origin.service == 3 ? "MyAnimeList · Jikan" : selection.origin.siteTitle
            Text(providerName).font(.caption.weight(.semibold)).foregroundStyle(Color.accentColor)
            Text(name).font(.title2.bold()).accessibilityAddTraits(.isHeader)
            if let role = selection.person.role ?? profile?.identity.role, !role.isEmpty {
                Text(role).font(.subheadline).foregroundStyle(.secondary)
            }
            if let aliases = profile?.aliases, !aliases.isEmpty {
                Text(aliases.joined(separator: " · ")).font(.subheadline).foregroundStyle(.secondary)
            }
        }
    }

    private var relatedPeople: [TrackingEntitySelection] {
        let seed = selection.character ? selection.person.voiceActors : []
        var seen = Set<String>()
        return ((profile?.people ?? []) + seed).map {
            TrackingEntitySelection(person: $0, origin: selection.origin, tracking: selection.tracking,
                                    character: !selection.character)
        }.filter { !$0.person.name.isEmpty && seen.insert($0.id).inserted }
    }

    private func relationshipRow(_ person: IosTrackingPerson, opens: Bool) -> some View {
        row(name: person.name, subtitle: person.role, opens: opens) {
            portrait(person.image, size: 44)
        }
    }

    private func workRow(_ credit: IosTrackingRelated, opens: Bool) -> some View {
        row(name: credit.item.title, subtitle: credit.relation, opens: opens) {
            let imageURL = Self.originalURL(credit.item.coverUrl)?.absoluteString
            TrackingCoverImage(urlString: imageURL) {
                RoundedRectangle(cornerRadius: AppShape.thumbnail).fill(.quaternary)
            }
            .frame(width: 36, height: 50)
            .clipShape(.rect(cornerRadius: AppShape.thumbnail))
        }
    }

    private func row<Artwork: View>(name: String, subtitle: String?, opens: Bool,
                                    @ViewBuilder artwork: () -> Artwork) -> some View {
        HStack(spacing: 12) {
            artwork().accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text(name).font(.subheadline.weight(.semibold))
                if let subtitle, !subtitle.isEmpty {
                    Text(subtitle).font(.caption).foregroundStyle(.secondary)
                }
            }
            Spacer()
            if opens { Image(systemName: "chevron.forward").font(.caption).foregroundStyle(.tertiary) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(.thinMaterial, in: .rect(cornerRadius: AppShape.card))
        .contentShape(.rect)
        .accessibilityElement(children: .combine)
    }

    private func portrait(_ raw: String?, size: CGFloat) -> some View {
        let url = Self.originalURL(raw)?.absoluteString
        return TrackingCoverImage(urlString: url) {
            Circle().fill(.quaternary).overlay { Image(systemName: "person").foregroundStyle(.secondary) }
        }
        .frame(width: size, height: size)
        .clipShape(.circle)
        .accessibilityHidden(true)
    }

    private static func originalURL(_ raw: String?) -> URL? {
        guard let raw, let url = URL(string: raw),
              url.scheme?.lowercased() == "https", url.host?.isEmpty == false,
              url.user == nil, url.password == nil else { return nil }
        return url
    }

    @MainActor private func load() async {
        let attempt = retry
        guard completedRetry != attempt else { return }
        let token = UUID()
        loadToken = token
        loading = true
        failed = false
        let cancellation = IosCancellation()
        defer { if loadToken == token { loading = false } }
        do {
            let result = try await withTaskCancellationHandler {
                try await selection.tracking.entityProfile(service: selection.origin.service,
                    character: selection.character, remoteId: selection.person.id, cancellation: cancellation)
            } onCancel: { cancellation.cancel() }
            guard !Task.isCancelled, loadToken == token else { return }
            profile = result ?? profile
            failed = result?.incomplete == true
            completedRetry = attempt
        } catch {
            if !Task.isCancelled, loadToken == token {
                failed = true
                completedRetry = attempt
            }
        }
    }
}
