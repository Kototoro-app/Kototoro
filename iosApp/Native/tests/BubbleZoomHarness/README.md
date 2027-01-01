# Independent iOS Smart Zoom gesture verification

A tiny UIKit harness that builds the production Swift controller, native C++ adapter, Android Pure network implementation, and original bundled weights, without building the Kotlin framework or installing over Kototoro.

Boot an **existing iPhone simulator**, then run from a checkout on Mac:

```sh
iosApp/Native/tests/BubbleZoomHarness/run.sh <SIMULATOR_UUID>
```

It copies only the needed sources into a new temporary directory and runs two actual XCUITest long-press → drag → release gestures. The independent bundle ID is `org.skepsun.bubblezoomqa.isolated`; neither this test nor the script modifies the Kototoro application's data or creates or erases a simulator. Retains logs and screenshots under the printed temporary directory. Screenshots display the synthetic QA fixture, not the full Kototoro reader UI.

The original 416×704 test image was generated from geometric panels/ellipses/tail and generic system-font lettering for this test; no downloaded artwork or copyrighted work is used. At two rendered page sizes, the test observes actual non-hidden outline masks of distinct sizes and verifies that letting go dismisses the overlay. A separate small grayscale image checks top-left source coordinates, nonzero crop origin, and a clipped resident tile over the image. The narrower case has margin for magnification; the wider case regresses the padding-related size threshold: transparent outline preprocessing borders should not prevent an otherwise magnifiable balloon.

Full app regression and orientation/split/strip lifecycle should additionally be validated in the actual Kototoro reader.
