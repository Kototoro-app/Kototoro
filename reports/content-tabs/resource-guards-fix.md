# Kaynak guard düzeltmeleri (orta riskli bulgular)

Kapsam: `C:/Users/pulsa/Desktop/Github/kototoro/wt-guard`
Branch: `fix/desktop-resource-guards`
Başlangıç HEAD: `97256752c`; merge sonrası taban: `b320036d2`
Kaynak rapor: `reports/content-tabs/resource-crash-audit.md` (satır numaraları o rapordan)
Yöntem: okuma + düzenleme + `git diff` / `grep`. Derleme ve test çalıştırılmadı (CI'da).

## Bulgu -> düzeltme

| # | Bulgu (rapor) | Dosya:satır (düzeltme sonrası) | Düzeltme |
|---|---|---|---|
| 1 | Korunmasız `writeText` ile grup dışa aktarımı | `DesktopSourceGroupsTab.kt:100` | `runCatching { File(directory, file).writeText(text) }`; hata `error` durumuna yazılıyor, başarıda `error = null` |
| 1b | Aynı dosyadaki korunmasız `store.save(...)` çağrıları (yazma hatası tik işleyicisinden kaçıyordu) | `DesktopSourceGroupsTab.kt:57`, `:79`, `:126` | `runCatching { store.save(next) }`; bellek state'i yalnız yazma başarılıysa güncelleniyor (`onSuccess`), hata `error = it.message ?: it.javaClass.simpleName` ile gösteriliyor. Başarısız yazmada liste eski halinde kalıyor |
| 2 | Pencere ikonu `painterResource("icons/app.png")` korumasız | `DesktopMain.kt:102` | `icon = if (desktopIconExists("icons/app.png")) painterResource(...) else null`; dosya yoksa ikon atlanıyor, pencere açılmaya devam ediyor |
| 3 | Ham dinamik `painterResource` — tablet nav ikonu | `DesktopTabletChrome.kt:117` | `rememberDesktopPainter("icons/$resource.svg")`; kullanılmayan `painterResource` importu kaldırıldı |
| 4 | Ham hesaplanmış `painterResource` — tablet önizleme favori ikonu | `DesktopTabletPreview.kt:58` | `rememberDesktopPainter("icons/${...}.svg")` |
| 5 | Ham `painterResource` — kütüphane çoklu seçim çubuğu (pin/unpin, indir) | `DesktopLibraryBatch.kt:79`, `:81` | `rememberDesktopPainter(...)` (tam nitelikli çağrılar kaldırıldı) |

Davranış değişikliği yalnız hata yolunda: eksik kaynak artık `DesktopFallbackIcon`'a düşüyor, yazma hatası uygulamayı düşürmüyor. Renk/boyut/yerleşim değişmedi; yeni metin eklenmedi.

## Merge

`git merge origin/fix/desktop-missing-filter-icons -m "Merge missing icon fallback"` -> **fast-forward** (`97256752c..b320036d2`), çakışma yok, `-m` mesajı kullanılmadı (ff). Gelen değişiklikler: `DesktopIcons.kt` (yeni), `DesktopSourceIconsTest.kt`, `build.gradle`, dört çağrı yerinde `rememberDesktopPainter`'a geçiş, `reports/content-tabs/filter-icon-crash.md`.
Sonuç: yardımcı tek dosyada (`DesktopIcons.kt`), bu branch onu tekrar tanımlamıyor.

## Kalan ham `painterResource`

Hesaplanan adla gelen ham çağrı kalmadı (`grep -rn 'painterResource("icons/\$'` -> sonuç yok; `DesktopIcons.kt` içindekiler yardımcının kendisi).
Geriye yalnız sabit literal adlar kaldı (`DesktopTabletPreview.kt:56,57,59` ve diğer dosyalar); `desktopIcons` listesinde 54/54 mevcut olduğu raporda doğrulanmıştı ve çökme riski yok.

## Doğrulanmayanlar

- Derleme ve test çalıştırılmadı; `rememberDesktopPainter` / `desktopIconExists` çağrılarının derlendiği CI'da görülecek.
- Compose Desktop `Window(icon = null)` kabulü API bilgisine dayanıyor; derleme ile doğrulanmadı.
- `desktopIconExists("icons/app.png")` yolunun `prepareDesktopAppIcons` çıktısıyla birebir eşleştiği build çıktısında kontrol edilmedi.
