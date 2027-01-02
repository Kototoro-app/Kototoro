// Compile: swiftc iosApp/Kototoro/VideoPausedSeekOutcome.swift iosApp/Scripts/tests/VideoPausedSeekOutcome/main.swift -o /tmp/paused-seek-gate
// This contract verifies that either callback alone cannot settle the seek or advance confirmed history.
func gate() -> VideoPausedSeekOutcome {
    VideoPausedSeekOutcome(target: 19.0, origin: 0.5)
}
do {
    var g = gate()
    precondition(g.nativeFinished(success: true, actual: 19, playerTime: 19) == .waiting)
    precondition(g.prerollFinished(success: false, playerTime: 19) == .failed(0.5))
    precondition(g.prerollFinished(success: true, playerTime: 19) == .ignored)
}
do {
    var g = gate()
    precondition(g.nativeFinished(success: true, actual: 19, playerTime: 19) == .waiting)
    precondition(g.fail() == .failed(0.5)) // bounded deadline
    precondition(g.prerollFinished(success: true, playerTime: 19) == .ignored)
}
do {
    var g = gate()
    precondition(g.nativeFinished(success: true, actual: 25, playerTime: 25) == .waiting)
    precondition(g.prerollFinished(success: true, playerTime: 25) == .failed(0.5))
}
do {
    var g = gate()
    precondition(g.nativeFinished(success: true, actual: 19, playerTime: 19) == .waiting)
    precondition(g.cancel() == .cancelled(0.5))
    precondition(g.prerollFinished(success: true, playerTime: 19) == .ignored)
}
do {
    var g = gate()
    precondition(g.prerollFinished(success: true, playerTime: 19) == .waiting)
    precondition(g.nativeFinished(success: true, actual: 18.95, playerTime: 19) == .recovered(18.95))
    precondition(g.fail() == .ignored)
}
do {
    var g = gate()
    precondition(g.nativeFinished(success: true, actual: 18.95, playerTime: 18.95) == .waiting)
    precondition(g.prerollFinished(success: true, playerTime: 18.95) == .recovered(18.95))
    precondition(g.cancel() == .ignored)
}
do {
    var g = gate()
    precondition(g.nativeFinished(success: true, actual: 19, playerTime: 19) == .waiting)
    precondition(g.prerollFinished(success: true, playerTime: 0.5) == .failed(0.5))
}
do {
    var g = gate()
    precondition(g.prerollFinished(success: true, playerTime: 19) == .waiting)
    precondition(g.nativeFinished(success: false, actual: 19, playerTime: 19) == .failed(0.5))
}
print("Paused recovery gate: dual-callback settlement, failed/timeout/out-of-window/cancel origin, callback order and duplicate suppression passed.")
