# ORIGINAL_UI_SPEC.md — Kototoro v2.7.4 UI & Localization Specification

Extracted directly from `Kototoro-app/Kototoro` at commit `f0b4d546853d7f0c0471dfbef51e6ded76e05852` (`devel`).

## 1. Navigation Structure (`NavItem.kt` & `AppRoutes.kt`)
Default 5 bottom-navigation destinations (`defaultMainNavItems`):
1. **Home** (`nav_home`, `ic_home_selector`)
2. **History** (`nav_history`, `ic_history_selector`)
3. **Favorites** (`nav_favorites`, `ic_favourites_selector`)
4. **Explore** (`nav_explore`, `ic_explore_selector`)
5. **Feed** (`nav_feed`, `ic_feed_selector`)

Secondary/utility destinations (Downloads, Bookmarks, Statistics, Settings, Sources, Backup/Cache, About) are opened from top-bar action buttons / overflow menu instead of replacing `Feed` on the bottom bar.

## 2. Authoritative Color Schemes
### Light (`app/src/main/res/values/colors_kotatsu.xml`)
- `primary`: `#0059C8` · `onPrimary`: `#FFFFFF`
- `primaryContainer`: `#D9E2FF` · `onPrimaryContainer`: `#001944`
- `secondary`: `#575E71` · `secondaryContainer`: `#DBE2F9`
- `background`: `#FEFBFF` · `surface`: `#FBF8FD`
- `surfaceContainerLowest`: `#FFFFFF` · `Low`: `#F5F3F7` · `Container`: `#EFEDF1` · `High`: `#E9E7EC` · `Highest`: `#E3E2E6`
- `onSurface`: `#1B1B1F` · `onSurfaceVariant`: `#44464F` · `outline`: `#757780`

### Dark (`app/src/main/res/values-night/colors_kotatsu.xml`)
- `primary`: `#ABC7FF` · `onPrimary`: `#002F65`
- `primaryContainer`: `#00458F` · `onPrimaryContainer`: `#D7E3FF`
- `secondary`: `#BEC6DC` · `secondaryContainer`: `#3E4759`
- `background`: `#1A1B1F` · `surface`: `#121316`
- `surfaceContainerLowest`: `#0D0E11` · `Low`: `#1A1B1F` · `Container`: `#1F1F23` · `High`: `#292A2D` · `Highest`: `#343538`
- `onSurface`: `#C7C6CA` · `onSurfaceVariant`: `#C4C6D0` · `outline`: `#8E9099`

### AMOLED (`KototoroTheme.kt` `AmoledSurfaceColors`)
- `background` / `containerLowest`: `#000000`
- `containerLow`: `#121212`
- `container`: `#1A1A1A`
- `containerHigh`: `#222222`
- `containerHighest`: `#2A2A2A`
- `variant`: `#242424` · `bright`: `#303030`

## 3. Shape, Layout & Dimension Tokens
From `SharedInterfaceStyleTokens.kt`, `SharedContentCardStyle.kt`, `dimens.xml`:
- Screen horizontal padding: `16dp` (`dimens.xml: screen_padding`)
- Poster card cover radius: `12dp` (`ContentCoverCornerRadius = 12.dp`)
- Poster grid column gap: `8dp` (`grid_spacing = 8dp`)
- Poster grid row gap (title below cover): `16dp` (`posterGridRowSpacing(false) = 16.dp`)
- Top bar height: `64dp` (`mainTopBarHeight`), secondary: `56dp`
- Top bar circular button: `44dp` (`topBarButtonSize`), reader back/options: `48dp` (`ReaderChrome.kt`)
- Minimum touch target: `48dp`
- Group / dialog corner radius: `28dp` (`Material3Expressive`)
- Control / pill corner radius: `20dp`
- Settings group outer/inner radius: `24dp` / `4dp`

## 4. Typography (`KototoroTypography.kt`)
- `headlineLarge`: `32sp` SemiBold · `headlineMedium`: `28sp` SemiBold · `headlineSmall`: `24sp` SemiBold
- `titleLarge`: `22sp` SemiBold · `titleMedium`: `16sp` SemiBold · `titleSmall`: `14sp` Medium
- `bodyLarge`: `16sp` Regular · `bodyMedium`: `14sp` Regular · `bodySmall`: `12sp` Regular
- `labelLarge`: `14sp` Medium · `labelMedium`: `12sp` Medium · `labelSmall`: `11sp` Medium

## 5. Multi-Language / Localization
- Original Kototoro ships **70 `res/values-*` locales** containing **4,925 string entries** in `values/strings.xml`.
- Rust UI introduces a zero-allocation static lookup table (`crates/ui/src/i18n.rs`) mirroring core navigation, screen headers, actions, and reader strings across English, Hindi, Spanish, French, Japanese, Chinese, Russian, and Portuguese.

## 6. Screen Preservation Mapping
1. **Home** — Continue Reading card, quick stats, Recently Read rail, Favorites preview, Explore rail, top-right Search + Settings/Downloads buttons.
2. **History** — Date-grouped (`Today`, `Yesterday`, `Earlier`) list with covers, progress bar, resume, remove/clear.
3. **Favorites** — Header (`Favorites` + Search pill + Filter/Overflow pills), rounded Category strip (`All favorites`, `Read later`, custom), Filter chips (`On device`, reading statuses), poster grid (`12dp` radius, `8dp` col / `16dp` row gap, source badge bottom-left, content-type pill bottom-right, rating badge top-right).
4. **Explore** — Source switcher pills, search pill, sort chips, expandable Genre/Tag panel, poster grid, pagination.
5. **Feed** — Chapter updates feed for Favorites & latest updated manga (matching original `R.id.nav_feed`), plus quick refresh & jump straight to reader.
6. **Manga Details** — Tinted cover backdrop, floating `44dp` Back + action pill (`Share` / `Download` / `Refresh`), hero poster + rating badge, source chip, Category / Heart / Status controls, `28dp`/rounded Metadata card with progress bar, expandable Description, tappable Genre chips, Chapters/Bookmarks tabs, floating bottom action bar (`List` / `Bookmarks` pill + wide `Continue` / `Start reading` pill).
7. **Reader** — Edge-to-edge canvas, `48dp` floating circular Back + centered Title/Chapter pill + `48dp` Options circle, floating bottom scrubber pill (`|<` slider `>|`), options bottom sheet, chapter picker.
8. **Settings / Utility Hub** — Opened from top-right Settings button on Home/Favorites/Feed (Downloads, Bookmarks, Statistics, Sources, Appearance including Language selector, Reader Defaults, Backup & Cache, About).
