# i18n dalga 2f — si, sr, ta, te

Tarih: 2026-12-04 · Dal: `i18n/w2f` · Worktree: `wt-w2f`

## Kapsam

| Dil | Önce eksik | Eklenen string | Kalan |
|-----|-----------|----------------|-------|
| si (Sinhala) | 450 | 394 | 56 |
| sr (Sırpça) | 444 | 392 | 52 |
| ta (Tamilce) | 448 | 392 | 56 |
| te (Telugu) | 450 | 394 | 56 |

Toplam eklenen çeviri: **1572 string** (`strings.xml`).

Ek olarak her dilde istenen 5 anahtar eklendi (dil başına 5, toplam 20 giriş):

- `chapter_words_count`, `chapter_pages_count`, `chapters_missing` — plurals, `strings.xml`
  (İngilizcede bulundukları dosya).
- `pref_huggingface_mirror_values` — string-array, `strings.xml`; değerler (`native`,
  `hf_mirror`) çevrilmeden birebir kopyalandı.
- `external_import_result_duplicates` — plurals, `plurals.xml`.

`values-<tag>/strings.xml` içindeki `pref_huggingface_mirror_entries` dizisi zaten
vardı, dokunulmadı.

## Kalan 56 / 52 kalem

Hepsi `values/*.xml` içinde `translatable="false"` işaretli marka adı, istemci kimliği,
URL ve biçim desenleridir (ör. `app_name`, `anilist_clientId`, `url_github`,
`percent_string_pattern`). Kural gereği çevrilmedi ve dil dizinine kopyalanmadı.
`values-<tag>/constants.xml` dört dilde de yok.

## Doğrulama

- `comm -23` kalan eksik: `translatable="false"` hariç dört dilde de **0**
  (56/52/56/56 sayıları yalnızca çevrilmeyen sabitlerdir).
- Yer tutucular: eklenen 1572 string için `%` biçim belirteçleri (tür, sayı ve sıra)
  İngilizceyle karşılaştırıldı → **fark yok**. `%` karakter sayısı her anahtarda aynı.
- Yinelenen anahtar: `uniq -d` dört dilde de **boş**. Not: `nsfw` ve `nsfw_16`
  sr ve ta dosyalarında zaten vardı; bu iki anahtar için eklenen kopya silindi,
  mevcut çeviri korundu.
- XML: sekiz dosya (`4 × strings.xml`, `4 × plurals.xml`) PowerShell `[xml]` ile
  ayrıştırıldı → **8/8 geçerli**; her dosyada tek `<resources>` / `</resources>`.
- `&amp;` içeren İngilizce satırlarda çeviri `&` gerektirmediği için düz metin
  kullanıldı; hiçbir çeviride kaçışsız `&`, `<`, `>` veya `'` yok.
- Değişen dosya sayısı: 8. Mevcut çevirilere dokunulmadı; `git diff --numstat`
  yalnızca ekleme gösteriyor (sr/ta `plurals.xml` dosyalarında dosya sonu satır sonu
  eklendiği için 1 silme görünüyor, içerik değişmedi).

## Doğrulanmayan

- Gradle/aapt derlemesi çalıştırılmadı; Android kaynak birleştirmesi denenmedi.
- Çevirilerin dilbilgisel kalitesi bağımsız bir gözle denetlenmedi.
