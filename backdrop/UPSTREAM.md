# Upstream: backdrop

- **Artifact:** `io.github.kyant0:backdrop:2.0.0`
- **Upstream repository:** <https://github.com/Kyant0/AndroidLiquidGlass>
- **License:** Apache-2.0 (full text in [`LICENSE`](LICENSE))

## Provenance

The module uses Kotlin Multiplatform with Android and JVM targets at the same upstream version, 2.0.0.

- `src/main/kotlin` is configured as `commonMain`; its existing local patches are retained.
- `src/androidMain/kotlin` contains the four original Android `actual` files.
- `src/skikoMain/kotlin` contains the four original Skiko `actual` files; `jvmMain` depends on it.
- The four formerly flattened common files again contain their published `expect` declarations.

The upstream import contained 30 common, four Android and four Skiko Kotlin files. The restored
platform sources and common declarations come from the published 2.0.0 source jars.

| Source archive | SHA-256 |
| --- | --- |
| `backdrop-2.0.0-sources.jar` | `8277e21a2dc270931a3dfb175805dac5303f541e20e01bf05d1a714e8f6c032a` |
| `backdrop-android-2.0.0-sources.jar` | `23a987f64d7de69cc1f6751da96712030bc4bc488a5f48d8244935264b0ec5d6` |

The initial Android-only import omitted `skikoMain` and flattened `expect/actual`. That restriction was
removed for Windows UI sharing on 2026-10-04. Android keeps its SDK support checks; desktop uses Skia
RuntimeEffect, shaders and render effects from the original Skiko implementation.

## Local modifications
-------------------
1. `com/kyant/backdrop/DrawBackdropModifier.kt` -- `DrawBackdropNode.onGloballyPositioned`
   published `layoutCoordinates` on every layout pass, and the property is backed by
   `neverEqualPolicy()`, so each publish notified its readers and the window never stopped
   invalidating. The node now remembers the position/size of the last publish and republishes
   only when that geometry changes, using `Backdrop.relativePositionOf` (`LayerBackdrop` reports
   `layerCoordinates.localPositionOf(coordinates)` so route transitions moving the backdrop and its
   consumers together do not republish). The coordinates *instance* is deliberately not part of the
   comparison: with a shared-transition scope in the tree, the callback alternates between the
   lookahead and the regular `LayoutCoordinates` of the same node, so an instance check
   republishes forever even while nothing moves.

   Measured on a Redmi K70 (e2ed20be), untouched history screen: this write was 35% of all
   snapshot writes and is now zero. The screen still redraws for unrelated reasons (the lazy
   grid re-measures every frame), so this is a real reduction, not a settled page.

2. `com/kyant/backdrop/DrawBackdropModifier.kt`, `com/kyant/backdrop/BackdropEffectScope.kt` --
   when a surface has a render effect (blur/lens), `DrawBackdropNode` records its backdrop layer
   at reduced resolution and scales it back up (originally a fixed 1/2, now
   `BackdropQuality.inputScale`). The backdrop is
   re-rendered every frame while content scrolls underneath, and on the iOS-style glass chrome
   that was the dominant RenderThread/GPU cost (Perfetto: `flush layers` 1.5-1.7 ms per frame,
   3-5 ms in the slowest frames). `BackdropEffectScopeImpl.update` takes the scale and hands
   effects a matching density and size, so dp-based parameters (blur radius, lens height,
   corner radii) keep their visual size; the backdrop itself is still positioned with the real
   density so `layerBlock` inverse transforms stay correct. Surfaces without a render effect
   are unchanged (scale 1).
   `BackdropQuality.inputScale` (snapshot state) sets the scale process-wide with Haze's
   `HazePerformanceMode` presets: `PERFORMANCE` 0.5, `BALANCED` sqrt(0.625) ~= 0.79 (default),
   `QUALITY` 1 (full resolution). Nodes read it while resolving effects, so live surfaces
   re-resolve and redraw.
   An individual backdrop can supply an `effectInputScale` multiplier. Android's compact chapter
   sheet uses 0.5 on Performance and Balanced, and 1 on Quality for full-resolution glass.
   Its foreground and the neighbouring dock stay at their usual resolution.
   The immersive progressive blur uses 1/2 on Performance and Balanced, and 1 on Quality. Its radius reaches
   zero at the content edge, so at 1/2 it fades the copy out over the last few pixels of radius instead of
   showing a resampling seam there. It first records the page into a screen-size layer and halves that, because
   drawing a wide page bitmap straight into the half-size layer skips pixels and makes fine screentone flicker.
   `recordBackdropBlock` applies blur padding translation and `1 / resolutionScale` only around the
   captured `backdrop.drawBackdrop(...)` call so `onDrawBackdrop` base fills (using `DrawScope.size`)
   cover the full padded recording buffer uniformly at all quality presets. It draws to the canvas of the
   scope it is called in, so `onDrawBackdrop` can also record the capture into another layer.

   Status: compiled, not yet measured or visually compared on device.

3. `com/kyant/backdrop/shadow/ShadowModifier.kt`, `shadow/InnerShadowModifier.kt`,
   `highlight/HighlightModifier.kt`, new `internal/RecordKey.kt` -- ported from the upstream
   performance proposal [#126](https://github.com/Kyant0/AndroidLiquidGlass/issues/126), item 1
   (branch `ntvien/AndroidLiquidGlass:perf/record-shadow-layers-once`, not merged upstream). The
   shadow, inner shadow and highlight layers are recorded again only when size, density, layout
   direction, inner shape or a parameter other than alpha changes; alpha stays a layer property,
   so press/fade animations no longer re-record. Also resets the inner shadow's `prevRadius` on
   detach.

4. `com/kyant/backdrop/effects/Lens.kt`, `internal/Shaders.kt`, `effects/ColorFilter.kt` -- ported
   from #126 item 4 (branch `perf/vibrancy-in-lens`). `lens(..., saturation)` applies saturation
   inside the refraction shader, so `vibrancy()` + `lens()` costs one render pass less; it falls
   back to `colorControls(saturation)` when the lens cannot run (API < 33, zero refraction). The
   old four-argument `lens` stays as a hidden overload. Kototoro's `SharedLiquidGlassSurface` and
   `SwipeableFilterChip` pass `saturation = 1.5f` instead of calling `vibrancy()` when a lens runs.

   The compact chapter panel opts into `BottomClippedBackdrop`. Its filtered input covers the visible
   height plus overscan in 128-texel increments. The full logical panel still defines the lens.

   Status for 3 and 4 (Android 17 device, iOS interface style, debug build, A/B against the same
   build without them, two interleaved rounds): bottom-tab switching GPU p99 17 -> 12-14 ms, p90
   10 -> 9 ms; home scrolling unchanged. Glass over vivid covers differs by at most 21/255 (the
   saturation now runs after the blur instead of before); the top bar differs by at most 3/255.

5. `CachedGlassShape` lets large fixed-radius glass surfaces (such as the compact chapter panel,
   reader options/chapter sheets, search filter overlays, glass menus, and details summary cards)
   reuse a Kyant rounded rectangle without full-size path mask uploads or an offscreen foreground
   layer. It caches four small corner spandrel clip paths (`ClipOp.Difference`, skipping bottom
   corners while clipped below the viewport, also exposed via `clip(...)` for sibling-content
   surfaces) plus small nine-patch alpha masks for the hairline border, highlight and shadow, while
   keeping the original outline for the lens and for sizes where Kyant compresses the corners, and
   exposing `contains(...)` (backed by a cached per-density corner scanline table) for curved hit-testing.
   `Mask.prepare` and `internal/Outline.kt` allocate a temporary `Path` when clipping `Outline.Rounded`
   so `RoundedCornerStyle.Circular` highlights never dereference a null path.
   Artwork, text and the directional highlight shader stay live. Because the foreground and hairline
   use ordinary source-over drawing inside the corner clip, surfaces whose backdrop sets
   `prefersAutoCompositing = true` render with `CompositingStrategy.Auto` rather than allocating a
   panel-sized offscreen buffer. Cached shadow tiles already have the interior removed, so they
   skip the separate clearing layer. `RoundedCornerStyle.Circular` corners take no clip paths: the
   layer's own outline cuts them, which needs no mask. The paths still cost one of the surface's
   full size in every frame that draws the content again, about 1.5 ms on a large foldable's
   chapter pane, which stands in a frame with circular corners anyway. For source-over and additive highlights, each tile applies
   the rim blend directly without overlap. Keep one instance per fixed radius on the UI thread to
   reuse the clip paths and masks across visits.

6. `Backdrop.kt` (`ResizingBackdrop`), `DrawBackdropModifier.kt`, `Shadow.isUnbuffered`, `Highlight.isUnbuffered` --
   for a surface that changes its size in every frame, such as the continue reading card. A buffer or mask as large as
   the surface is made again for each new size, so such a surface avoids them: its filtered input keeps the size the
   surface grows to, the shadow is drawn straight onto the page, and the blurred rim becomes a few plain strokes whose
   strength follows the same blur. Both in-place versions need circular corners and otherwise fall back to the buffered
   ones. Surfaces with another backdrop are drawn as before.
