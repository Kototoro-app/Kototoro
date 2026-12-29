import SwiftUI

/// One row of filters above a page's works, scrolled sideways when it does not fit. Every page with such a row uses
/// this one, so a selected filter looks the same everywhere. Whether the row scrolls away with the page is the page's
/// own choice.
struct FilterBar<Chips: View>: View {
    @ViewBuilder let chips: () -> Chips

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: AppSpacing.group) {
                HStack(spacing: AppSpacing.group) { chips() }
                    .padding(.horizontal, AppSpacing.page)
                    .padding(.vertical, 4)
            }
        }
        // Glass grows a little past its shape while it is pressed.
        .scrollClipDisabled()
    }
}

/// A filter of a [FilterBar]: an optional icon, its name and how many works it holds.
struct FilterChip<Icon: View>: View {
    private let title: String
    private let count: Int?
    private let selected: Bool
    private let action: () -> Void
    private let icon: Icon

    init(_ title: String, count: Int? = nil, selected: Bool, action: @escaping () -> Void,
         @ViewBuilder icon: () -> Icon) {
        self.title = title
        self.count = count
        self.selected = selected
        self.action = action
        self.icon = icon()
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                icon
                Text(verbatim: title).lineLimit(1)
                if let count { Text(verbatim: "\(count)").monospacedDigit().opacity(0.8) }
            }
            .font(.filterChip)
        }
        .filterChipStyle(selected: selected)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

extension FilterChip where Icon == EmptyView {
    init(_ title: String, count: Int? = nil, selected: Bool, action: @escaping () -> Void) {
        self.init(title, count: count, selected: selected, action: action) { EmptyView() }
    }
}

/// A condition in effect; tapping it takes the condition away.
struct RemovableFilterChip: View {
    let title: String
    let remove: () -> Void

    var body: some View {
        Button(action: remove) {
            HStack(spacing: 6) {
                Text(verbatim: title).lineLimit(1)
                Image(systemName: "xmark").imageScale(.small)
            }
            .font(.filterChip)
        }
        .filterChipStyle(selected: true)
        .accessibilityLabel(String(localized: "移除条件：\(title)"))
    }
}

extension View {
    /// The look of a button in a [FilterBar], also for one that opens a sheet instead of choosing a filter.
    func filterChipStyle(selected: Bool) -> some View {
        Group {
            if selected { buttonStyle(.glassProminent) } else { buttonStyle(.glass) }
        }
        .contentShape(.hoverEffect, .capsule)
        .hoverEffect(.highlight)
    }
}

extension Font {
    /// The label of a button in a [FilterBar].
    static var filterChip: Font { .subheadline.weight(.medium) }
}
