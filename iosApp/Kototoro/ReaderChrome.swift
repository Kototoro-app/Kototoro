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
            .glassEffect(.regular, in: .rect(cornerRadius: AppShape.card, style: .continuous))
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
        glassEffect(.regular.interactive(), in: .capsule)
    }
}
