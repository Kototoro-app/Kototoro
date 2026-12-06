# Kaynak sekmesi — paket başlığının altındaki satırlar çizilmiyor

Tarih: 2026-12-05
Branch/worktree: `fix/desktop-sources-list` / `c:/Users/pulsa/Desktop/Github/kototoro/wt-src`
Taban: `97256752c` (build/test). Worktree bu commit'e fast-forward edildi.

Kanıt görüntüsü: `C:/Users/pulsa/Pictures/Screenshots/Ekran görüntüsü 2026-12-05 143705.png`
— `Kaynak (40)`, başlık `tr / 40 kaynak`, sağda aşağı ok, altında boş alan; 40 satır yok.

## 1. Üretim/çizim zinciri

`DesktopExtensionsPanel.kt` (düzeltme öncesi satırlar):

| Adım | Yer |
|---|---|
| `entries` (arama + etkin/devre dışı + facet filtresi) | 596-598 |
| `packagesBySource = sourcePackagesByName(state.installedEntries)` | 601 |
| `rows = buildSourceListRows(entries, packagesBySource, collapsedPackageIds)` | 603-605 |
| `buildSourceListRows` (grup kuralı `size > 1`, üyeler `if (packageId !in collapsedPackageIds)`) | `DesktopSourceSwitch.kt:181-215` |
| `SettingsGroup(weight(1f).fillMaxWidth().verticalScroll(...))` | 721-722 |
| `rows.forEachIndexed { when (row) ... }` | 727-729 |
| `PackageHeader` dalı (başlık + ok) | 730-788 |
| `SourceRow` dalı | 790-840 |
| Sorunlu satır: `SettingsSplitSwitchRow(modifier = Modifier.weight(1f))` | 825 |

## 2. Olasılık tablosu

| # | Olasılık | Kanıt | Sonuç |
|---|---|---|---|
| a | `rows` 41 öğe üretmiyor / gruplama eşleşmiyor | `PackageHeader.sourceCount = members.size`; ekranda 40 yazıyor ⇒ `members` 40. `buildSourceListRows` aynı `collapsedPackageIds` ile önce başlığı ekliyor, sonra `if (packageId !in collapsedPackageIds)` üyeleri ekliyor (`DesktopSourceSwitch.kt:196-209`). Derlenmiş jar'ın bytecode'unda bu dal doğrulandı (`Set.contains` → `ifne` ile üye döngüsü atlanıyor). | **Değil** — `rows` 41 |
| b | `collapsedPackageIds` grup kimliğini içeriyor / varsayılan kapalı | Host durumu `emptySet()` ile başlıyor (`DesktopExtensionsPanel.kt:68`). Ok yönü `row.collapsed` ile aynı kümeden: `collapsed = packageId in collapsedPackageIds`; görüntüdeki **aşağı** ok yalnız `collapsed == false` iken çiziliyor (`rotate(0f)`), yani küme boş. | **Değil** — grup açık |
| c | `SourceRow` dalına giriliyor ama satırlar ölçülmüyor (sıfır yükseklik) | `SettingsSplitSwitchRow`, aldığı `modifier`'ı kendi iç `Row`'una uyguluyor (`SharedSettingsRows.kt:367`); o `Row`'un ebeveyni `SettingsRowTile`'ın `Column`'ı (`SharedSettingsRows.kt:132`). `weight(1f)` burada **dikey** ağırlık olarak okunuyor. Bu `Column`, `SettingsGroup`'un `verticalScroll`'u içinde sonsuz `maxHeight` ile ölçülüyor; Compose'un `RowColumnMeasurePolicy` kuralı gereği sonsuz ana eksende `targetSpace = mainAxisMin = 0` olur ve ağırlıklı çocuk **0 yükseklik** alır. Yani 40 satır compose ediliyor, her biri 0 yüksekliğinde çiziliyor; grup yalnızca başlık kartını gösteriyor. | **Kök neden** |
| d | `SettingsValueRow` trailing/ok tıklamayı yutuyor | `trailing` yuvasındaki `Icon` tıklanabilir değil; `clickable` satırın kendisinde (`SharedSettingsRows.kt:241-246`). Tıklamayı tüketen bir katman yok. | **Değil** (kod gereği; çalıştırılarak doğrulanmadı) |

Karşılaştırma: Paketler sekmesindeki kaynak satırları `SettingsSplitSwitchRow(modifier = Modifier.padding(start = 24.dp))` ile çağrılıyor (`DesktopExtensionsPanel.kt:521-534`), yani weight taşımıyor; orada satırlar görünüyor. Bu, (c)'yi doğrulayan fark.

## 3. Düzeltme

`DesktopExtensionsPanel.kt`:

- Yeni `ManagedSourceSwitchRow` composable'ı eklendi (satır ~565-615): satırın **host hücresi** `Box(Modifier.weight(1f))` ile ağırlığı alıyor, `SettingsSplitSwitchRow` ağırlıksız (yalnız `Modifier`) çiziliyor. JSON kaynağının silme düğmesi aynı satırda kalıyor.
- `SourceRow` dalı bu composable'ı çağırıyor; `source-settings:*`, `source-enabled:*`, `json-source-remove:*` test tag'leri aynen korundu.
- Yeni renk, boyut, bileşen yok; yalnız mevcut `Box`, `Row`, `SettingsSplitSwitchRow` kullanıldı.

## 4. Prob

`desktop-app/src/test/kotlin/org/skepsun/kototoro/desktop/app/DesktopSourceGroupRenderTest.kt`

1. `forty sources of one package build one header and forty member rows` — `buildSourceListRows` saf birim testi: 40 kaynak + tek paket → 41 satır, başlık sayısı 40 (a'yı sabitler).
2. `member rows keep their height under a package header` — prodüksiyon `ManagedSourceSwitchRow`'u prodüksiyon konteynerinde (`SettingsGroup` + `weight(1f)` + `verticalScroll`) çizer; iki `source-settings:*` düğümünün başlığın altında ve **sıfırdan büyük yükseklikte** olduğunu doğrular. Düzeltme öncesi bu test kırmızıdır (satır yüksekliği 0).

Not: Mevcut prob kiti (`DesktopRepositoriesProbe` vb.) tek kaynaklı bir JAR kuruyor (`installedEntries.single().sourceNames == listOf(...)`), bu yüzden gerçek panelde çok kaynaklı bir paket oluşturamıyor. Prob bu nedenle prodüksiyon satır renderer'ını ve konteynerini doğrudan çizer; paneli açan varyant için çok kaynaklı fixture gerekir.

## 5. Doğrulama

- `git diff --stat` ile değişen dosyalar.
- `buildSourceListRows` hesabı: `size = 1 (başlık) + 40 (üye) = 41`; başlık sayacı `members.size = 40`.
- Derleme/çalıştırma **yapılmadı**: bu makinede Android SDK yok; `desktop-app` derlemesi `:mihon-desktop-compat` için `-PmihonCompatibilityDirectory=<pinned API>` istiyor ve bu dizin checkout'ta yok. Test ve düzeltme **CI'da koşulacak**.

## 6. Doğrulanmayan

- Gradle derlemesi ve JUnit/Compose test koşumu (yukarıdaki ortam engeli).
- Düzeltilmiş panelin ekran görüntüsü.
- (d) tıklama davranışı yalnız kod okumasıyla değerlendirildi; çalıştırılarak denenmedi.
