// Run: swiftc iosApp/Kototoro/VideoSkipMarkers.swift iosApp/Scripts/tests/VideoSkipMarkers/main.swift -o /tmp/test-video-markers && /tmp/test-video-markers
import Foundation

let suite = "markers.test." + UUID().uuidString
let defaults = UserDefaults(suiteName: suite)!
defer { defaults.removePersistentDomain(forName: suite) }
let key = VideoSkipMarkers.key(source: "a.b", work: "c")
let other = VideoSkipMarkers.key(source: "a", work: "b.c")
precondition(key != other)
var markers = VideoSkipMarkers.read(key: key, defaults: defaults)
precondition(markers == .init())
for bad in [Double.nan, .infinity, 0, -1, 100, 101] {
    precondition(!markers.canToggle(.intro, position: bad, duration: 100))
}
markers.toggle(.intro, position: 12.5, duration: 100)
markers.toggle(.outro, position: 10, duration: 100)
precondition(markers.introEnd == 12.5 && markers.outroStart == nil)
markers.toggle(.outro, position: 90, duration: 100)
markers.write(key: key, defaults: defaults)
precondition(VideoSkipMarkers.read(key: key, defaults: defaults) == markers)
precondition(VideoSkipMarkers.read(key: other, defaults: defaults) == .init())
var episode = VideoSkipSession()
precondition(episode.opening(markers: markers, start: 0, duration: .nan) == nil)
precondition(episode.opening(markers: markers, start: 1, duration: 100) == 12.5)
precondition(episode.opening(markers: markers, start: 2, duration: 100) == nil) // seek backwards / switch stream
precondition(!episode.reachedEnding(markers: markers, position: 89.9, duration: 100))
precondition(episode.reachedEnding(markers: markers, position: 90, duration: 100))
precondition(!episode.reachedEnding(markers: markers, position: 91, duration: 100))
for start in [12.5, 20] {
    var resume = VideoSkipSession()
    precondition(resume.opening(markers: markers, start: start, duration: 100) == nil)
}
var shorter = VideoSkipSession()
precondition(shorter.opening(markers: markers, start: 0, duration: 9) == nil)
precondition(!shorter.reachedEnding(markers: markers, position: 9, duration: 9))
var another = VideoSkipSession()
precondition(another.opening(markers: markers, start: 0, duration: 100) == 12.5)
markers.toggle(.intro, position: 0, duration: .nan)
markers.toggle(.outro, position: 0, duration: 0)
markers.write(key: key, defaults: defaults)
precondition(defaults.object(forKey: key) == nil)
print("Passed: per-work scope and round trip, invalid times, overlapping ranges, exact boundaries, resume, one-shot, short/unknown duration, reset and independent clears.")
