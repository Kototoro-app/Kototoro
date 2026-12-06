# Eklentiler sayfası: içerik genişliği hizası

Tarih: 2026-12-05
Branch: `fix/desktop-extensions-widths` (base `249b95f85`)

## 1. Düzen zinciri ve ölçüler

### Tam sayfa (`DesktopScreen.EXTENSIONS`)

| Katman | Dosya:satır | Genişlik / padding |
|---|---|---|
| Sayfa inseti | `DesktopApp.kt:176-180` | `start = 24.dp`, `end = DesktopRailReservedWidth`, `bottom = 24.dp` |
| Rail payı | `DesktopApp.kt:119` | `contentRailEndPadding = if (reading) 0.dp else DesktopRailReservedWidth` |
| Rail payı değeri | `DesktopTabletChrome.kt:147` + `core-ui/.../TabletVerticalBar.kt:43` | `8.dp * 2 + 56.dp = 72.dp` |
| Panel kökü | `DesktopExtensionsPanel.kt:106` | `Column(Modifier.fillMaxSize())`, `spacedBy(16.dp)` |
| Üst satır | `DesktopExtensionsPanel.kt:112` | `Row(Modifier.fillMaxWidth())` (önceden: bleed) |
| Sekme kutusu | `DesktopExtensionsPanel.kt:118` | `Box(Modifier.weight(1f))` |
| Sekme şeridi | `ExtensionManagementTabs.kt:74-105` (sarma) / `106-142` (kaydırma) | 44.dp yükseklik, şerit yüzeyi |
| Arama | `DesktopExtensionsPanel.kt:677` | `Modifier.fillMaxWidth()` |
| Filtre/eylem satırı | `DesktopExtensionsPanel.kt:682` (`FlowRow`), `:719` (`SourceFacetBar`) | `fillMaxWidth()` |
| Grup listesi | `DesktopExtensionsPanel.kt:777` | `SettingsGroup` → içeride `fillMaxWidth()` |

Sayfa içerik kutusu: x = 24 … W-72 (sağdan 72 dp). Yani arama, filtre, grup ve üst satır aynı sağ kenarda (W-72) bitmeli.

### Inline mod (More kabuğu)

| Katman | Dosya:satır | Genişlik / padding |
|---|---|---|
| Sayfa inseti | `DesktopApp.kt:176-180` | `start 24`, `end 72` |
| More ana sütun | `DesktopMorePanel.kt:120-121` | `Row(fillMaxSize)`, sol sütun `280.dp` |
| Ayırıcı | `DesktopMorePanel.kt:151` | `1.dp` |
| Detay sütunu | `DesktopMorePanel.kt:153` | `Box(Modifier.weight(1f))` = x 305 … W-72 |
| Inline sarmalayıcı | `DesktopMorePanel.kt:605` | `Box(Modifier.fillMaxSize().padding(horizontal = 24.dp))` |
| Panel kökü | `DesktopExtensionsPanel.kt:106` | `Column(Modifier.fillMaxSize())` |

Inline içerik: x = 329 … W-96 (sağdan 96 dp = 72 rail + 24 More). More kabuğundaki diğer Settings sayfaları da aynı 24 dp'yi kullanır (`DesktopMorePanel.kt:572-611`), yani sağ boşluk onlarla aynı.

Panelin kendisi yatay padding eklemiyor; tek 24 dp inline'da More kabuğundan, tam sayfada ise rail inseti + 0 dp'den geliyor. Bu 24 dp ile çakışma yoktu.

## 2. Kök neden

**Tam sayfada üst satır rail'e taşıyordu.** `DesktopExtensionsPanel.kt` (eski `:110`) satırı `desktopRailBleed().fillMaxWidth()` ile çiziliyordu. `bleedEnd` (`FloatingTopBarScaffold.kt:90-98`) çocuğu `maxWidth + 72.dp` ile ölçüp raporlanan genişliği kırpıyor; `fillMaxWidth()` bu genişletilmiş sınırı doldurduğu için satır x = 24 … **W** aralığına yayılıyordu.

Sonuç: `extension-settings-open` ve `extension-add` düğmeleri içerik kenarının (W-72) 72 dp sağında, rail'in ayırdığı şeridin içinde kalıyordu. Arama alanı, filtre ve grup satırları ise W-72'de bitiyordu. Ekran görüntüsündeki "sekme şeridi sağda uzuyor / rail ile ilişkisi belirsiz" ve sağ kenarların tutmaması bundan geliyordu.

**Inline modda sekme şeridi kırpılıyordu.** `ExtensionManagementTabs` şeridi tek bir kapsül içinde `horizontalScroll` kullanıyor; ağırlıklı kutunun genişliği dört sekmeye yetmediğinde son sekme kapsülün kenarında kesiliyordu (More detay sütunu daraldığında). Bu, "sekme şeridi sağda kesiliyor" görüntüsünü üretiyordu.

## 3. Değişiklikler

1. `DesktopExtensionsPanel.kt:112` — üst satır her iki modda da `Modifier.fillMaxWidth()`. `desktopRailBleed()` kaldırıldı; satır artık sayfanın içerik kutusunda kalıyor ve düğmeler arama/grup satırlarıyla aynı sağ kenarda bitiyor.
2. `DesktopExtensionsPanel.kt:133` — inline modda `wrap = inline` geçiliyor.
3. `ExtensionManagementTabs.kt:46-51, 74-105` — isteğe bağlı `wrap` parametresi. `true` iken sekmeler `FlowRow` içinde ayrı kapsüller olarak sarılıyor (aynı `surfaceContainerHigh.copy(alpha = .72f)` / `outlineVariant.copy(alpha = .24f)` renkleri, aynı `height/2` köşe yarıçapı, 8/4 dp mevcut aralık değerleri). Varsayılan `false` olduğu için Android ve mevcut sekme genişliği testleri değişmiyor.
4. Sekme çizimi `ExtensionManagementTabItem` içine çıkarıldı; `extensions-tabs`, `extensions-tab:$index` testTag'leri, seçim animasyonları, TV odak/klavye davranışı ve rozet aynen korundu.

## 4. Öğe genişlikleri (önce → sonra)

| Öğe | Önce | Sonra |
|---|---|---|
| Üst satır (tam sayfa) | x 24 … W (bleed, +72 dp) | x 24 … W-72 |
| Settings/Add düğmeleri | x … W (rail şeridinde) | x … W-72 |
| Sekme şeridi (inline) | ağırlıklı kutuda kırpılan kapsül | `FlowRow`, satır satır sarar, kırpma yok |
| Arama alanı | x 24 … W-72 | değişmedi |
| Filtre satırı / facet çubuğu | x 24 … W-72 | değişmedi |
| Grup satırları (`SettingsGroup`) | x 24 … W-72 | değişmedi |

## 5. Doğrulanmayanlar

- Derleme/çalıştırma yapılmadı (talimat: CI'da derlenir); Kotlin derleyicisi ve Compose testleri bu ortamda çalıştırılmadı.
- Piksel ölçümü yapılmadı; tablolardaki değerler koddaki `dp` sabitlerinden ve düzen zincirinden hesaplandı.
- Sarma dalının gerçek ekran görüntüsü alınmadı; `FlowRow` içindeki kapsül görünümü kodla kuruldu, gözle doğrulanmadı.
- Sekmelerin hangi pencere genişliğinde taştığı ölçülmedi; sarma yalnızca inline moda verildi, tam sayfa tek kapsülde kaldı (minimum pencere 920 dp'de dört sekmenin sığdığı koddaki genişliklerden hesaplandı, ölçülmedi).
