# Masaüstü dosya seçicileri: Swing'den yerel diyaloğa

Branch: `fix/desktop-native-file-dialogs` · Base/HEAD: `97256752c`

## Sorun

Windows'ta "Yedekten geri yükle" ve "Dışa aktar" düğmeleri `JFileChooser` açıyordu; kullanıcı ekran görüntüsünde
başlığı "Open", `Look in: Belgeler`, `Files of type: Kototoro / Kutsuz yedek ZIP'i` olan klasik Metal görünümlü
Swing penceresi görünüyordu.

## Önce / sonra

| Önce | Sonra |
|---|---|
| `javax.swing.JFileChooser` + `FileNameExtensionFilter` | `java.awt.FileDialog` (Windows'ta Explorer diyaloğu) |
| Diyalog başlığı varsayılan ("Open"/"Save") | Eylemin mevcut metni başlık (yeni string eklenmedi) |
| `Files of type` açılır kutusu | Dosya adı alanında joker desen (`*.zip`, `*.json`) |
| `selectedFile = File("...")` ile ön dolu ad | `FileDialog.file = "..."` ile ön dolu ad |
| `selectedFile.toPath()` | Yardımcının döndürdüğü `File?` / `null` |

Ortak yardımcı: `desktop-app/src/main/kotlin/org/skepsun/kototoro/desktop/app/DesktopFileDialogs.kt`
(`openFile`, `saveFile`, `chooseDirectory`, `chooseSaveDirectory`).

## Değişen çağrı yerleri

Tüm yollar `desktop-app/src/main/kotlin/org/skepsun/kototoro/desktop/app/` altında.

| Dosya:satır | İşlev | Çağrı |
|---|---|---|
| `DesktopBackupsPanel.kt:51` | Yedek dışa aktarma | `saveFile(".../kototoro-library-<ts>.zip", "zip")` |
| `DesktopBackupsPanel.kt:68` | Yedekten geri yükleme (ekran görüntüsündeki pencere) | `openFile("zip")` |
| `DesktopApp.kt:329` | Kaynak/JAR içe aktarma | `openFile("jar","apk","cs3")` |
| `DesktopDictionaryRulesPage.kt:66` | Sözlük kuralı içe aktarma | `openFile("json")` |
| `DesktopDictionaryRulesPage.kt:71` | Sözlük kuralı dışa aktarma | `saveFile("kototoro-dictionary-rules.json","json")` |
| `DesktopReplaceRulesPage.kt:104` | Değiştirme kuralı içe aktarma | `openFile("json")` |
| `DesktopReplaceRulesPage.kt:109` | Değiştirme kuralı dışa aktarma | `saveFile("kototoro-replace-rules.json","json")` |
| `DesktopExtensionImport.kt:97` | Eklenti yerel dosya içe aktarma | `openFile("jar","apk","cs3","json")` |
| `DesktopNovelTranslationContent.kt:242` | Çeviri metni dışa aktarma | `saveFile("translation.txt")` |
| `DesktopReaderPanels.kt:278` | Upscaler ZIP kurulumu | `openFile("zip")` |
| `DesktopDownloadsPanel.kt:95` | Tüm indirmeleri dışa aktarma (dizin) | `chooseSaveDirectory(...)` |
| `DesktopDownloadsPanel.kt:217` | Tek indirmeyi dışa aktarma (dizin) | `chooseSaveDirectory(...)` |
| `DesktopWebDavPanel.kt:183` | WebDAV yerel çıktı dizini (dizin) | `chooseDirectory(...)` |

Dokuz dosyada 42 ekleme / 102 silme; on üç çağrı yerinin onu yerel `FileDialog`, üçü dizin seçici.

## Filtre davranışı

- Tek uzantı: `file = "*.zip"`; birden fazla: `file = "*.jar;*.apk;*.cs3"` (Windows native filtre listesinde noktalı
  virgülle ayrılmış desen).
- Aynı uzantı listesi `FilenameFilter` olarak da verildi; yerel diyaloğun filtreyi okuduğu platformlarda (macOS/Linux)
  seçim süzülür, Windows'ta liste zaten joker ile süzülür.
- `Files of type` açılır kutusu artık yok: eski açıklama metinleri (`backups.filterName`, `backups.filterNameBoth`,
  `browse.importFilter`, `extensions.localFileFilter`) kodda kullanılmıyor; i18n anahtarları silinmedi.
  `dictionaryRules.filter` ve `replaceRules.filter` diyalog başlığı olarak kullanılmaya devam ediyor.
- `tool.archives` yalnızca eski filtrenin açıklamasıydı; kabul edilen uzantı değişmedi (`zip`).

## Dizin davranışı

Windows'ta AWT `FileDialog` klasör seçemiyor (`apple.awt.fileDialogForDirectories` macOS anahtarı; `FileDialog`'un
klasör modu yok). Karar tablosundaki gibi mevcut davranış korundu: üç dizin çağrısı `DesktopFileDialogs` içinde
`JFileChooser(DIRECTORIES_ONLY)` kullanıyor, `dialogTitle` ve başlangıç dizini aynı, "Save" düğmesi isteyen iki indirme
dışa aktarması `showSaveDialog`, WebDAV `showOpenDialog` ile açılıyor.

## İptal ve doğrulama davranışı

- İptalde yardımcı `null` döner; çağrı yerleri `?.let { }` veya `?: return@<Düğme>` ile hiçbir şey yapmaz.
- Yedek akışındaki doğrulamalar (ZIP uzantısı kontrolü, önizleme, var olan dosyanın üzerine yazma onayı) controller'da
  olduğu gibi duruyor; çeviri dışa aktarmasındaki `CREATE_NEW` (var olan dosyaya yazmayı reddetme) korundu.
- `testTag` kimlikleri değişmedi: `backup-export`, `backup-open`, `webdav-local-open/choose`, `download-export-all`,
  `download-export:<key>`, `extension-import-file`, `dictionary-rules-export`. `DesktopBackupsProbe` yalnızca
  `assertExists()` yapıyor, diyaloğu açmıyor; etkilenmiyor.
- Modalite: `FileDialog(owner(), ...)` sahibi görünür ilk `java.awt.Frame` (Compose'un `ComposeWindow`'u); pencere
  diyalog açıkken devre dışı kalır. Görünür çerçeve yoksa `null` sahip kullanılır (yerel diyalog yine açılır).

## Doğrulanmayanlar

- Derleme/çalıştırma yapılmadı (talimat: CI'da derleme yok). Kotlin derleyicisi çalıştırılmadı, `compileKotlin`
  sonucu görülmedi.
- Yerel diyaloğun görünümü ve `*.zip` jokerinin Explorer'da nasıl listelendiği gözle doğrulanmadı.
- macOS/Linux'ta `FilenameFilter` davranışı ve `apple.awt.fileDialogForDirectories` yoluna dokunulmadığı için macOS
  davranışı çalıştırılarak doğrulanmadı; kod yolunda platform ayrımı yok (Windows yolu değişti, diğer platformlar
  `FileDialog`'un kendi yerel uygulamasını kullanır).
- İptal sonrası `FileDialog.getFile()` değerinin her platformda `null` döndüğü varsayıldı (AWT sözleşmesi); çalıştırarak
  doğrulanmadı.
- `grep -rn "JFileChooser" desktop-app desktop-runtime` sonucu **0 değil, 5**: hepsi `DesktopFileDialogs.kt` içinde
  (1 import, 1 KDoc, 3 kod satırı) ve yalnız dizin seçici için. Dizin seçicinin de yerel olması isteniyorsa ayrı bir
  Windows kabuk entegrasyonu (yeni bağımlılık veya PowerShell) gerekir; bu görevin sınırı dışında bırakıldı.
