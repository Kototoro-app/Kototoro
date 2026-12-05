# Eklentiler sayfası: iki sekmenin uzlaştırılması

Branch: `fix/desktop-extensions-reconcile` · Worktree: `wt-fixall` · Base: `3189194d7`
Kapsam: `DesktopExtensionsPanel.kt`, `DesktopScrollReader.kt`, `DesktopRepositoriesProbe.kt`.

## Kök sebepler

1. **`Box` çözülmüyor (Panel:114).** Birleşimde `androidx.compose.foundation.layout.Box` importu düşmüş;
   sekme şeridi `Box(Modifier.weight(1f))` içinde kalınca dosya derlenmiyordu. Import geri kondu
   (`DesktopExtensionsPanel.kt:12`).
2. **`expanded` çözülmüyor (Panel:499).** `InstalledExtensions` içinde `var expanded` durumu ve
   "Kaynakları gizle · N" düğmesi kaynak-edit branch'inden gelirken silinmiş, ama `if (entry.id in expanded)`
   bloğu dosyada kalmıştı. Durum (`:389`) ve düğme (`:479-490`, `extensions.showSources/hideSources`
   anahtarları) geri kondu; mevcut kaynak satırları bloğu (`:516+`) `expanded` ile eşleşiyor.
3. **`keyboardModifiers.isCtrlPressed` (ScrollReader:254).** `keyboardModifiers` bir `PointerEvent` özelliği,
   `isCtrlPressed` ise `PointerKeyboardModifiers` uzantısı. İkisi de import edilmemişti; `DesktopReaderCanvas.kt`
   wildcard yerine tek semboller eklendi: `androidx.compose.ui.input.pointer.isCtrlPressed` ve
   `androidx.compose.ui.input.pointer.keyboardModifiers` (`DesktopScrollReader.kt:35-36`).
4. **Kaynak sekmesi (başlık var, kaynak yok).** HEAD'de çizim yolu satır satır izlendi:
   `sourcePackagesByName` eşlemesi (`DesktopSourceSwitch.kt:150-154`) ve `buildSourceListRows` başlıkla
   birlikte üye satırları da üretiyor (`DesktopSourceSwitch.kt:196-209`); üyeler yalnızca
   `collapsed = packageId in collapsedPackageIds` iken atlanıyor (`:203-207`). Ev sahibi durum boş kümeyle
   başlıyor (`DesktopExtensionsPanel.kt:76`) ve `ManagedSources`'a aynen geçiyor (`:140-142`); çizim döngüsü
   `rows.forEachIndexed` (`:727`). Yani "yalnız başlık" durumunun tek kod dalı, kimliği `collapsedPackageIds`
   içinde olan gruptur. Depoda bu kümenin başlangıçta dolduğu bir yol bulunamadı; sorun yeniden üretilemedi
   (bkz. "Doğrulanmayanlar"). Varsayılan davranış kodda **açık** ve `DesktopSourceSwitchTest` bunu doğruluyor
   (`open package header is followed by every member row`).

## Geri konan davranış

- Packets (Paketler): kurulu paket satırı korunur; `entry.sourceNames` doluysa "Kaynakları gizle · N" /
  "Kaynaklar · N" düğmesi satırdaki update/uninstall düğmelerinin önünde durur; açıkken kaynaklar paketin
  altında `SettingsSplitSwitchRow` olarak çizilir (etiket kaynağın ayarlarını açar, anahtar yalnız açar/kapatır).
  Kilitli kaynaklar (`state.lockedSources`) pasif kalır; `onOpenSource` verilmişse o kullanılır.
- Kaynaklar: paket grubu varsayılan açık; başlık `AndroidStrings.format("extension_source_count", …)` ve döndürme
  oku korunur. testTag'ler (`extension-sources:<id>`, `extension-source:<name>`, `extension-source-open:<name>`,
  `source-package:<id>`, `source-enabled:<name>`, `source-enable-list`, …) değişmedi.
- `DesktopRepositoriesProbe` paket düğmesini artık yok saymıyor: `extension-sources:<pkg>` önce var olmalı,
  tıklanınca `extension-source:<name>` görünmeli, ikinci tıkla kapanmalı (write fazı).

## Derleme

Yerel derleme **tamamlanamadı**; kod hatasından değil, bu makinede bulunmayan tescilli uyumluluk API'lerinden:

```
./gradlew.bat :desktop-app:compileKotlin -PwithDesktopApp=true --configure-on-demand --no-daemon
...
FAILURE: Build failed with an exception.
* Where:
Build file '...\mihon-desktop-compat\build.gradle' line: 58
* What went wrong:
Execution failed for task ':mihon-desktop-compat:verifyMihonCompatibility'.
> Supply -PmihonCompatibilityDirectory=<pinned API directory>
BUILD FAILED in 2m 3s
```

`:desktop-app:compileKotlin`, `:mihon-desktop-compat` projesine bağlı; o modülün `compileKotlin`'i
`verifyMihonCompatibility`'ye bağlı (`mihon-desktop-compat/build.gradle:249`). README'nin istediği sabitlenmiş
API dizini (`D:/tmp/kt-compat36` vb.) ve `AndroidCompat-1.0.jar`/`server-1.0.jar`/`android-jar-1.0.0.jar`
bu makinede yok; Gradle önbelleğinde de bulunmadı. Bu nedenle `BUILD SUCCESSFUL` alınamadı; CI (compatibility
arşivini indiren Windows işi) doğrulama için tek yol.

## Doğrulanmayanlar

- **BUILD SUCCESSFUL alınamadı** (yukarıdaki ortam engeli). Üç derleme hatasının kod düzeltmesi yapıldı; derleyici
  çıktısıyla doğrulanmadı.
- Kaynak sekmesindeki "40 kaynak altında satır yok" durumu **yeniden üretilemedi**; kod yolu ve birim testleri
  (mantık düzeyinde) bunun yalnızca katlanmış grup kimliğiyle oluşabileceğini gösteriyor.
- `DesktopRepositoriesProbe` (UI probe) çalıştırılmadı; test kaynağı derlenmedi (aynı compat engeli).
