# i18n wave 1c — zh, zh-rCN, zh-rTW, ja, ko

Branch: `i18n/w1c` (worktree `wt-tc`). Kaynak: `app/src/main/res/values/*.xml`.

## Eklenen stringler

| Dil | Eklenen satır | Toplam eksik (öncesi) | Kalan eksik |
|-----|---------------|----------------------|-------------|
| zh | 362 | 389 | 0 |
| zh-rCN | 21 | 48 | 0 |
| zh-rTW | 269 | 296 | 0 |
| ja | 393 | 420 | 0 |
| ko | 421 | 448 | 0 |

Toplam eklenen satır: 1466 (5 `strings.xml`), ayrıca 5 yeni `constants.xml`.

## Yapılanlar

- Eksik anahtarlar `comm -23` ile çıkarıldı; her anahtarın İngilizce metni `values/` içinde bulunduğu dosyaya eklendi.
- Bütün anahtarlar `values/strings.xml` ve `values/constants.xml` kaynaklıydı; çeviriler `strings.xml` sonuna, `</resources>` öncesine eklendi.
- `zh`/`zh-rCN` sadeleştirilmiş, `zh-rTW` geleneksel (繁) + Tayvan Mandarin kullanımı; `ja`/`ko` kendi kalıpları.
- Marka adları (Kototoro, Discord, Nostr, WebDAV, TMDB, Legado, TVBox, Usagi, Apple Books/Music/TV …) çevrilmedi.

## Çevrilmeyen, birebir kopyalanan anahtarlar

İngilizcede `translatable="false"` olan anahtarlar çevrilmedi, aynı değerle ve `translatable="false"` ile eklendi:

- `values/strings.xml` kaynaklı: `about_author`, `details_progress_below_one_percent`, `mangabaka`, `memory_usage_pattern`, `tmdb`, `url_afdian` (dile göre alt küme).
- `values/constants.xml` kaynaklı 27 anahtar (`*_clientId`, `*_clientSecret`, `url_*`, `sync_authority_*`, `github_updates_*` …) her dil dizinine `constants.xml` olarak kopyalandı.

Bu kopyalar yalnızca anahtar eşitliği kontrolünü (`comm -23` → 0) sağlamak için eklendi; Android bunları `translatable="false"` olduğu için yok sayar. Kontrolün `translatable="false"` anahtarları dışlaması istenirse bu dosyalar ve 6 string silinebilir.

## Doğrulama (çalıştırılan komutların çıktısı)

- `comm -23` (values vs her dil) → 5 dilde de `0`.
- Aynı dizinde yinelenen anahtar (`uniq -d`) → 0.
- Yer tutucu karşılaştırması (`%1$s`, `%2$d`, `%s`, `%d`, `%%`; yeni anahtarlar için iki yönlü `comm`) → eksik 0, fazla 0 (ja, ko, zh, zh-rCN, zh-rTW).
- Etiket dengesi: her dosyada `<string ` = `</string>` sayısı; `</resources>` kapanışı var.
- Kaçışlar korundu (`&amp;`, `&lt;`, `&gt;`); çıplak `&` yok (denetimde bulunan tüm `&` dizileri `&lt;`/`&gt;`).
- UTF-8, BOM yok.

Not: `zh`, `zh-rCN`, `zh-rTW` dosyalarında önceden var olan 2 adet çok satırlı string (`mark_as_completed_prompt`, `no_manga_sources_catalog_text`) tek satırda kapanmıyor; bu dosyalar bu değişiklikten önce de öyleydi, dokunulmadı.

## Doğrulanmayan

- `xmllint` ve Gradle/aapt2 bu ortamda yok; XML iyi-biçimliliği yalnızca etiket sayımı ve satır denetimiyle doğrulandı, gerçek derleme yapılmadı.
- Uygulama içi görsel kontrol (uzun metinlerin taşması, düğme genişliği) yapılmadı.
