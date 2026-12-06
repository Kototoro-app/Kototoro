# i18n dalga 2d — km, lt, lv, lzh, ml, ms, my

Tarih: 2026-12-04 · Dal: `i18n/w2d` · Worktree: `wt-w2d`

## Kapsam

| Dil | Önce eksik (toplam) | Çevrilebilir eksik | Eklenen string | Eklenen özel anahtar | Kalan çevrilebilir eksik |
|-----|--------------------|--------------------|----------------|----------------------|--------------------------|
| km (Kmerce) | 450 | 394 | 394 | 5 | 0 |
| lt (Litvanca) | 450 | 394 | 394 | 5 | 0 |
| lv (Letonca) | 450 | 394 | 394 | 5 | 0 |
| lzh (Edebi Çince) | 450 | 394 | 394 | 5 | 0 |
| ml (Malayalam) | 450 | 394 | 394 | 5 | 0 |
| ms (Malayca) | 447 | 392 | 392 | 5 | 0 |
| my (Burmaca) | 450 | 394 | 394 | 5 | 0 |

Toplam eklenen: **2756 string + 35 özel kayıt = 2791 kaynak**.
Kalan 56 (ms'de 55) anahtar `translatable="false"`; 27'si `values/constants.xml`
yapılandırma değeri, 29'u `values/strings.xml` içindeki sabit/desen anahtarıdır
(`app_name`, `url_*`, `*_pattern`, marka adları vb.). Bunlar çevrilmedi ve
`values-<tag>/constants.xml` oluşturulmadı.

## Eklenen özel anahtarlar

Her yedi dilde `strings.xml` içine:

- `chapters_missing` (plurals; lt one/few/other, lv zero/one/other, diğerleri one/other)
- `chapter_words_count` (plurals; `%s`)
- `chapter_pages_count` (plurals; `%d`)
- `pref_huggingface_mirror_values` (string-array; `native`, `hf_mirror` değerleri aynen)

Her yedi dilde `plurals.xml` içine:

- `external_import_result_duplicates` (plurals; `%1$d`)

## Doğrulama

- Eksik taraması (`comm -23`, kaynak `values/*.xml`): yedi dilde çevrilebilir eksik **0**.
- Yer tutucular: 394 anahtar için `%N$s`/`%N$d`/`%s`/`%%` belirteçleri ve sırası
  İngilizceyle karşılaştırıldı → **0 uyumsuzluk**. `%` karakter sayısı her anahtarda aynı.
  (İlk taramada ml'de 4, my'de 1 sıra sapması çıktı; düzeltildi, son tarama temiz.)
- XML: PowerShell `[xml]` ile 14/14 dosya ayrıştırıldı → **14 OK, 0 hata**.
- `</resources>`: yedi dilin `strings.xml` ve `plurals.xml` dosyalarında tek kapanış.
- Etiket dengesi: `resources`, `plurals`, `string-array`, `item`, `string` aç/kapa sayıları eşit.
- Çıplak `&` yok; `&amp;` kullanılan satırlarda varlık korundu.
- `values-<tag>/constants.xml`: yedi dilde de **yok**.
- Var olan çevirilere dokunulmadı; yalnız eksik anahtarlar `strings.xml` sonuna eklendi.

## Notlar / doğrulanmayan

- Çeviriler ana oturumda üretildi; bağımsız bir ana dil konuşuru denetimi **yapılmadı**.
  Terimler mevcut dosyalardaki karşılıklara (chapters=အခန်း/ဇំពូក vb.) uyduruldu.
- `reader_translation_paddle_model_sha256_default` kaynakta boş; boş string olarak eklendi.
- lv için `zero` çoğul biçimi eklendi; mevcut lv dosyaları yalnız one/other kullanıyordu,
  bu iki yeni anahtarla sınırlı tutuldu.
- `b+yue+Hant` gibi özel etiketli dizinlere ve diğer dillere dokunulmadı.
