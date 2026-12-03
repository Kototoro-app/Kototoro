# i18n dalga 2a — ab, arq, arz, as, b+yue+Hant, bci, be

Tarih: 2026-12-04 · Dal: `i18n/w2a` · Worktree: `wt-w2a`

## Kapsam

| Dil | Önce eksik | Eklenen string | Kalan çevrilebilir |
|-----|-----------|----------------|--------------------|
| ab (Abhazca) | 450 | 394 | 0 |
| arq (Cezayir Arapçası) | 450 | 394 | 0 |
| arz (Mısır Arapçası) | 450 | 394 | 0 |
| as (Assamca) | 450 | 394 | 0 |
| b+yue+Hant (Kantonca) | 450 | 394 | 0 |
| bci (Baoulé) | 450 | 394 | 0 |
| be (Belarusça) | 444 | 392 | 0 |

Toplam eklenen: **2756 farklı string** + 21 `plurals` maddesi + 7 `string-array`
= **2791 öğe**. Belarusçada `nsfw` ve `nsfw_16` zaten çevriliydi; bu iki anahtar
yinelenmeden atlandı (önce 444 eksik olmasının nedeni de bu 6 hazır anahtardır).

Her dilde ayrıca `chapters_missing`, `chapter_words_count`, `chapter_pages_count`
(`plurals`), `external_import_result_duplicates` (`values-<tag>/plurals.xml`) ve
`pref_huggingface_mirror_values` (`string-array`, öğeler `native` / `hf_mirror`
olarak birebir) eklendi.

## constants.xml

`values-<tag>/constants.xml` **oluşturulmadı**; yedi dilde de dosya yok. 56 çevrilmez
anahtarın 27'si `constants.xml` sabitleridir (istemci kimlikleri, URL'ler, sync
authority, marka adları, `*_pattern`), bunlar kopyalanmadı.

## Doğrulama

- `comm -23` kalan eksik: yedi dilde de çevrilebilir anahtar **0**; kalan 56 (be: 52)
  anahtarın tamamı `translatable="false"` kümesinde (`comm -23` ile ayrıca sınandı,
  nonNT = 0).
- Yer tutucular: 394 anahtar × 7 dil, biçim belirteçleri **sıra dahil** İngilizceyle
  karşılaştırıldı → **0 uyumsuzluk**. İlk turda 6 stringte sıra ters çıktı
  (`suggestions_source_usage_total` ab/as/yue, `episode_d_of_d` as,
  `novel_translation_edit_paragraph_at` as, `space_categories_shown_summary` as);
  düzeltildi ve yeniden doğrulandı.
- `%` sayısı: eklenen her anahtar için İngilizceyle aynı (0 uyumsuzluk).
- Yinelenen anahtar: ab/arq/arz/as/yue/bci 0; be'de 2 (zaten var olan `nsfw`,
  `nsfw_16`) tespit edilip yinelenen satırlar silindi → 0.
- XML: 14 dosya (`7 × strings.xml`, `7 × plurals.xml`) PowerShell `[xml]` ile
  ayrıştırıldı → **14/14 geçerli**; her dosyada tek `</resources>`.
- Ham `&` yok; `&amp;` yalnızca İngilizcedeki yerlerde korundu. Marka adları
  (Kototoro, Discord, Nostr, OpenAI, WebDAV, DLNA, Legado, TVBox/CMS, Usagi,
  Apple Books/TV/Music, JPEG/WebP/PNG/GIF/AVIF/JXL, ONNX) çevrilmedi.

## Notlar

- `ab` çevirileri kısa ve sade cümlelerle yazıldı; teknik terimlerde yerleşik
  ödünç sözcükler kullanıldı. Dilbilgisi bağımsız denetlenmedi — **şüpheli**.
- `bci` için mevcut dosya zaten Fransızca/İngilizce karışık olduğundan aynı çizgide
  sade Fransızca ağırlıklı metin yazıldı; Baoulé dilbilgisi **şüpheli**.
- `be` iki yinelenen satır dışında hazır çevirilere dokunulmadı.

## Doğrulanmayan

- Gradle/aapt derlemesi çalıştırılmadı; Android kaynak birleştirmesi denenmedi.
- Çevirilerin dilbilgisel kalitesi bağımsız bir gözle denetlenmedi.
