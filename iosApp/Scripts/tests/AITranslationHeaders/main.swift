// Compile: swiftc iosApp/Kototoro/AITranslation.swift iosApp/Scripts/tests/AITranslationHeaders/main.swift -o /tmp/ai-translation-headers
// The custom headers may hold the credentials of the reader's own endpoint, so no preset provider may receive them.
import Foundation

let text = "Authorization: Bearer own-endpoint\nX-Team: manga"

let custom = AITranslationSettings.requestHeaders(provider: AITranslationProvider.custom, text: text)
precondition(custom.map(\.0) == ["Authorization", "X-Team"])
precondition(custom.map(\.1) == ["Bearer own-endpoint", "manga"])

precondition(!AITranslationProvider.all.isEmpty)
for preset in AITranslationProvider.all {
    precondition(AITranslationSettings.requestHeaders(provider: preset.id, text: text).isEmpty, preset.id)
}
print("AI translation header contract passed")
