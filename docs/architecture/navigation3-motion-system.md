# Kototoro Navigation 3 Motion System

## Goals

Kototoro's app navigation has been cut over to `androidx.navigation3` (Phase A–C): the outer `NavHost` is now only the shell, and the immersive destinations (content list, details, search) are plain `NavKey`s pushed onto per-tab `MainNavState` back stacks and rendered by a single `MainTopLevelNavDisplay`. This document defines the motion language that governs how those scenes transition.

The goal is **semantics-first motion**: every navigation relation maps to one of a small set of motion presets, configured once at the `NavDisplay` level and overridden per scene through `NavMetadataKey`s. No per-screen ad-hoc timings, no turning navigation into decoration.

## Design Principles

1. **Animation expresses the navigation relation, not decoration.** Sibling switches, parent–child depth, entity expansion, immersive consumption, and transient surfaces each have their own motion language.
2. **One scene keeps one dominant motion.** A hero (shared element) transition does not stack a full page slide; a `ModalBottomSheet` does not stack a `NavDisplay` slide.
3. **Entity continuity beats page continuity.** List → details is not "a new page" but "this work unfolded": cover `sharedElement` and hero `sharedBounds` dominate over any horizontal slide.
4. **Predictive back is the interactive reverse of the enter animation.** Navigation 3 has an independent `predictivePopTransitionSpec` channel, and shared elements participate in the predictive gesture.
5. **Motion intensity scales with hierarchy depth.** Top-level switches are lightest, parent–child moderate, entity expansion strongest, reader/player deliberately restrained.

## Research Basis (official docs and issues)

- **Animate between destinations** (Android Developers, Navigation 3):
  `NavDisplay` supports global `transitionSpec` / `popTransitionSpec` / `predictivePopTransitionSpec`, and per-scene overrides through the `NavDisplay.TransitionKey` / `PopTransitionKey` / `PredictivePopTransitionKey` `NavMetadataKey`s written with the `metadata {}` DSL. When a scene defines no transform, `NavDisplay` falls back to the corresponding global default. Wrapping `NavDisplay` in a `SharedTransitionLayout` and passing the `sharedTransitionScope` removes jumpy entry transitions between scenes.
  https://developer.android.com/guide/navigation/navigation-3/animate-destinations
- **Navigation with shared elements** (Compose):
  `SharedTransitionLayout` must wrap `NavDisplay`; each screen uses `LocalNavAnimatedContentScope.current` as the `AnimatedVisibilityScope` for `Modifier.sharedElement` / `sharedBounds` with `rememberSharedContentState`. Predictive back is supported by **all** Navigation 3 versions; enabled by default on Android 15+ (API 35+) and gated behind a developer option on API 34; with `targetSdk 37` and `android:enableOnBackInvokedCallback` already set, Kototoro exercises predictive back on API 36 devices.
  https://developer.android.com/develop/ui/compose/animation/shared-elements/navigation
- **Set up predictive back** (Compose): default system animations on Android 15+.
  https://developer.android.com/develop/ui/compose/system/predictive-back-setup
- **nav3-recipes issues**:
  - `#86` — Navigation 3 intentionally does not map `NavKey` data into `SavedStateHandle`; the sanctioned pattern is injecting the key directly into the ViewModel (already applied: `SearchViewModel` uses `@AssistedInject`; the source name travels through `PendingContentListNavigation`).
  - `#253` — scene-level metadata transitions are the current recommended API (docs cover them; Kototoro already uses them).
  - `#248` — a "sliding backstack" requires a custom `SceneStrategy` (adaptive/multi-pane). Kototoro is single-pane; not in scope.
  - `#212` — animation gaps with multi-pane `ListDetailSceneStrategy`; unaffected for single-pane `SinglePaneSceneStrategy`.

## Motion Primitives

| Semantics | Primitive | Motion |
|---|---|---|
| Sibling switches (tabs, spaces) | **FadeThrough** | alpha crossfade + very light scale (≈0.985), no horizontal travel |
| Parent–child depth (list → category/source, settings → sub-page, details → tracking) | **Hierarchical** | restrained horizontal shared axis (≈1/3 width) + fade; not a full page turn |
| Work entity expansion (list → details) | **HeroExpand** | cover `sharedElement` + card/hero `sharedBounds` + Z/Y expansion + backdrop reveal + staggered detail rows; no full-width slide |
| Immersive consumption (details → reader/player) | **ImmersiveFade** | short fade + very light scale; video players even more restrained |
| Tool workspace (search, full-screen filter layers) | **ZAxisLayer** | forward/back depth: incoming scale 1.03→1, outgoing scale 1→0.97, plus fade |
| Sheets / dialogs / menus / tables / pager | **ComponentMotion** | owned by Material components, never the `NavDisplay` |

## Kototoro Mapping

| Surface | Current (Phase C) | Target |
|---|---|---|
| Top-level tab switch (10 tabs) | `NavDisplay` default | **FadeThrough** (global default) |
| Space switch | same-stack relayout | **FadeThrough** |
| Explore → source (`ContentListNavKey`) | full-width horizontal slide | **Hierarchical** |
| Content list → details (`DetailsNavKey`) | **HeroExpand** or explicit Legacy slide | iOS Glass uses a stationary staged reveal for HeroExpand. Material retains shallow horizontal depth. |
| Search (`SearchNavKey`) | default fade | **ZAxisLayer** |
| Reader / player (outside Navigation 3 today) | n/a | **ImmersiveFade** when migrated |
| Sheets (chapters, filter, sort, reader settings) | Material 3 native | unchanged |

### Android iOS Glass details

The main NavDisplay and the standalone content-list activity select the same staged preset for
iOS Glass with HeroExpand. The origin stays in place until its transition finishes. Reduced
effects or zero animator duration select an immediate change. The explicit Legacy slide keeps
its original preset.

The details entry's seekable visibility transition supplies one 450 ms timeline. The cover
travels for 385 ms, with horizontal movement and sizing slightly ahead of vertical travel
and up to 9 dp of lift. The 280 ms return launches immediately from the details cover with an
ease-out deceleration back into the list slot, keeping only the bare poster artwork in flight
while card badges and progress bars fade on the stationary slot. On Back (including interactive
Predictive Back seek and cancel unwind), foreground details groups dismiss early (`0–38%` of
return progress) while `Artwork` dissolves monotonically across `0–98%` directly into the
origin list without re-applying the `dimOrigin` scrim, avoiding a dark dip or late brightness
flash. Predictive Back seeks this timeline directly. Chrome protection follows the scene
lifecycle.

| Group | Nominal interval | Motion |
| --- | --- | --- |
| Artwork | 20–205 ms | Scale from 1.05 to 1 through 385 ms |
| Toolbar | 115–345 ms | Settle down 8 dp |
| Title | 135–345 ms | Rise 10 dp |
| Metadata | 180–385 ms | Rise 14 dp from 0.98 scale |
| Dock | 195–420 ms | Rise 19 dp from 0.97 scale |
| Description | 225–425 ms | Rise 16 dp from 0.982 scale |
| Tags | 260–450 ms | Rise 11 dp |

The reveal computes when the cover clears each measured group along the path. A delayed
group starts from zero opacity at clearance and finishes within the same timeline. This
keeps a long diagonal flight from exposing text halfway through its fade. The cover keeps
its list key and snapshot as Coil resolves. Unmatched covers reveal in place.

In Android’s iOS Glass style, **Appearance → Interaction and behavior → Details transition
speed** controls both directions of Hero expand. The slider defaults to 100% and runs from
50% to 200% in steps of 5%. Double speed halves the durations. Both navigation hosts
use the same clock and compensate for Compose’s nonzero animator duration scale once.
Disabled animations and reduced effects still skip the reveal. Interactive Back follows
the finger at every speed. Other presets keep their system timing.

Only a direct push from the visible list keeps its bars mounted before the clock attaches.
Returning to an existing details entry from search or a source leaves those bars hidden.
The shell retains the originating list's scroll offset through a seek or cancellation.
Hidden controls suppress pointer input, focus and accessibility actions via a persistent
`Modifier.Node` without mid-transition recomposition. Both top and bottom origin chrome bars
follow the same `0–120 ms` seekable alpha window while suppressing input during the fade;
while transparent across a direct push they remain mounted in composition but unplaced so
touches, focus, and drawing pass straight through to Details without a mid-return cold mount.
The shell backdrop and the screen reuse the same recorded scene. The collapsed dock fades its
action row independently of the unplaced chapter panel, and the long supplemental section avoids
a full-height offscreen buffer. A direct details push keeps the shell backdrop registered. While
returning to Favourites, the pager measures the visible category first and defers adjacent-page
preloading briefly after the return settles (waking immediately on horizontal swipe). Shared
book and video header modifiers default to no motion.

## Implementation Architecture

`MainTopLevelNavDisplay` selects per-entry presets from `KototoroMotionCatalog`.

```kotlin
enum class KototoroMotion { FadeThrough, Hierarchical, HeroExpand, ZAxisLayer, ImmersiveFade }

// (prevTop, top) relation -> preset; fall back to FadeThrough for tab/space switches.
fun KototoroMotion.forRelation(prev: MainNavKey?, top: MainNavKey): KototoroMotion
```

- `NavDisplay` receives the global **FadeThrough** triple (`transitionSpec` / `popTransitionSpec` / `predictivePopTransitionSpec`) — this covers tab and space switches, which re-enter `NavDisplay` through a changed entries list.
- Each entry adds per-scene metadata (already the mechanism in place) keyed by `KototoroMotion.forRelation(prev, key)`:

```kotlin
return metadata {
    put(NavDisplay.TransitionKey, preset.enter)
    put(NavDisplay.PopTransitionKey, preset.pop)
    put(NavDisplay.PredictivePopTransitionKey, preset.predictivePop)
}
```

- Presets are pure functions over `AnimatedContentTransitionScope<Scene<*>>` returning `ContentTransform`, composed from `MainNavigationMotion` timings (extended with per-primitive constants).
- Shared elements and predictive back ride the existing infrastructure: root `SharedTransitionLayout`, `LocalNavAnimatedContentScope.current` provided per entry, `PredictivePopTransitionKey` defined on each preset. API 36 test devices exercise the predictive gesture without extra flags.

### Not in scope

- Multi-pane / adaptive `SceneStrategy` (sliding backstack, two-pane) — Kototoro is single-pane.
- Reader / player transitions — separate surfaces outside Navigation 3; adopt **ImmersiveFade** when they migrate.
- `ModalBottomSheet` / dialogs / menus / in-tab pager — Material components keep their own motion.
- Any per-destination ad-hoc timings.

## Rollout and Verification

1. Extract `KototoroMotion` and preset table (behavior-preserving refactor of today's slide). Gate: `:app:compileDebugKotlin` + `:app:compileDebugUnitTestKotlin`.
2. Apply semantics: ContentList → **Hierarchical**, Details → **HeroExpand**, Search → **ZAxisLayer**, global **FadeThrough**. Gate: compile + targeted space JVM tests + arm64 APK install.
3. On-device manual check on `ecd4369c` (API 36): tab switch = fade; Explore → source = shallow axis with list load; content list → details = hero + backdrop + floats (no full-width page turn); back gesture (predictive) reverses hero; search = Z-axis.
4. Conventional commit per step (`feat(nav3): ...` / `refactor(nav3): ...`).
