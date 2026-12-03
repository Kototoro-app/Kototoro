# i18n wave 2e — nb-rNO, ne, nn, or, pa, pa-rPK

Branch: `i18n/w2e` · Worktree: `wt-w2e` · Kaynak: `app/src/main/res/values/*.xml`

## Sonuç

| Dil | Önce çevrilebilir eksik | Eklenen kaynak | Kalan eksik |
|---|---|---|---|
| nb-rNO | 393 | 398 | 0 |
| ne | 393 | 398 | 0 |
| nn | 393 | 398 | 0 |
| or | 394 | 399 | 0 |
| pa | 394 | 399 | 0 |
| pa-rPK | 394 | 399 | 0 |
| **Toplam** | **2361** | **2391** | **0** |

`Eklenen kaynak` = string + plurals + string-array girdisi. `Önce çevrilebilir eksik` yalnız `<string>` anahtarlarını sayar; tablodaki fark, her dilde ayrıca eklenen 4 plurals + 1 string-array girdisidir.

## Yöntem

- Eksikler `comm -23` ile çıkarıldı; `translatable="false"` anahtarları (55–56 adet: marka adları, URL'ler, istemci kimlikleri, biçim kalıpları) hiç eklenmedi.
- Eksiklerin tamamı `values/strings.xml` içindeydi; diğer alt dosyalarda eksik yoktu.
- Çeviri, yer tutucu ve etiket doğrulaması yapan `i18n_translate` aracıyla üretildi (gemini); her dil tek çağrıda işlendi ve doğrudan `i18n/w2e` dalına commit edildi.
- Araç sonrası kalanlar elle eklendi: her dilde `reader_translation_paddle_model_sha256_default` (kaynakta boş), nb-rNO'da `discovery_feed_bulk_all_in_library`; ayrıca istenen 5 anahtar: `chapters_missing`, `chapter_words_count`, `chapter_pages_count` (plurals, `strings.xml`), `external_import_result_duplicates` (plurals, `plurals.xml`), `pref_huggingface_mirror_values` (string-array).
- `pref_huggingface_mirror_values` değerleri yapılandırma sabiti olduğu için (`native`, `hf_mirror`) çevrilmeden aynen eklendi.

## Doğrulama

- `comm -23` (kaynak anahtarlar − hedef anahtarlar), `translatable="false"` hariç: altı dilde de **0**.
- Yer tutucu ve etiket dizisi: eklenen tüm `<string>` anahtarlarında İngilizce ile birebir, **0 uyuşmazlık** (gawk ile `%1$s`/`%d`/`%%` ve `<tag>` dizisi karşılaştırıldı).
- Araç dört dilde iki anahtarda yer tutucu sırasını değiştirmişti (`space_categories_shown_summary`, `suggestions_source_usage_total`); sıra İngilizceyle aynı olacak şekilde elle düzeltildi.
- XML well-formed: 60 dosyada 0 hata (PowerShell `[xml]`).
- Yinelemeli anahtar: 0. Her dosyada `</resources>` mevcut.
- `values-*/constants.xml` yok; marka/URL kopyası eklenmedi; var olan çevirilere dokunulmadı (yalnız eksik anahtarlar eklendi).

## Notlar

- `pa-rPK` dizininde var olan çeviriler zaten karışık (bir kısmı Gurmukhi, bir kısmı Urduca/Shahmukhi). Yeni girdiler Shahmukhi ile yazıldı; mevcut satırlara dokunulmadı.
- Araç `translated` sayıları: nb-rNO 391, ne 392, nn 392, or 393, pa 393, pa-rPK 393.
