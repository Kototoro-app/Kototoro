# i18n dalga 2c — fil, frp, got, gu, hr, jv, kk

Tarih: 2026-12-04 · Dal: `i18n/w2c` · Worktree: `wt-w2c`

## Kapsam

| Dil | Önce eksik (toplam) | Çevrilebilir eksik | Eklenen | Kalan çevrilebilir |
|-----|--------------------|--------------------|---------|--------------------|
| fil (Filipino) | 444 | 392 | 392 | 0 |
| frp (Arpitanca) | 450 | 394 | 394 | 0 |
| got (Gotça) | 450 | 394 | 394 | 0 |
| gu (Gucaratça) | 450 | 394 | 394 | 0 |
| hr (Hırvatça) | 448 | 392 | 392 | 0 |
| jv (Javaca) | 450 | 394 | 394 | 0 |
| kk (Kazakça) | 446 | 392 | 392 | 0 |

Toplam eklenen: **2752 string** (`strings.xml`) + zorunlu 5 anahtar × 7 dil
(3 plurals + 1 string-array `strings.xml` içinde, 1 plurals `plurals.xml` içinde) = **2787 kaynak**.

## Eklenen zorunlu anahtarlar

Her dilde `strings.xml` içine `chapters_missing`, `chapter_words_count`,
`chapter_pages_count` (plurals) ve `pref_huggingface_mirror_values` (string-array);
`plurals.xml` içine `external_import_result_duplicates` (plurals). string-array
değerleri (`native`, `hf_mirror`) teknik tanımlayıcı olduğu için çevrilmedi.

## Not: constants.xml ve çevrilebilir olmayanlar

Eksik listesinin dil başına 52–56 kalemi `translatable="false"` yapılandırma
değerleridir (istemci kimlikleri, URL'ler, sync authority). Bunlar çevrilmedi ve
dil dizinlerine kopyalanmadı; hiçbir `values-*/constants.xml` yok (0 dosya).

## Doğrulama (komut çıktısıyla)

- `comm -23` çevrilebilir eksik: yedi dilde de **0** (her dil ayrı ayrı ölçüldü).
- Yer tutucular: 2787 kaynağın her biri için `%` biçim belirteçleri (sıra dahil)
  İngilizceyle karşılaştırıldı → **fark yok** (7/7 dil, tüm anahtarlar).
  gu ve kk'de yazım sırasında 4+3 anahtarın yer tutucu sırası İngilizceye göre
  düzeltildi (`suggestions_source_usage_total`, `episode_d_of_d`,
  `space_categories_shown_summary`, `novel_translation_edit_paragraph_at`).
- XML: 14 dosya (7 `strings.xml` + 7 `plurals.xml`) PowerShell `[xml]` ile
  ayrıştırıldı → **14/14 geçerli**; dosya başına tek `</resources>`.
- Tekrarlanan anahtar: her dilde `name=` tekrarları **0**.
- `&amp;` içeren değerlerde varlık korundu; marka/URL adları çevrilmedi.

## Doğrulanmayan / şüpheli

- **got (Gotça)**: yaşayan bir dil değil; modern arayüz terimlerinin çoğu
  yapılandırılmış kök + ödünç sözcüktür. Terim seçimleri **şüpheli**; anadil
  denetimi yapılmadı.
- **frp (Arpitanca)**: yazım ORB'ye yakın tutuldu ama mevcut dosyadaki karışık
  yazımla birebir aynı standarda oturtulmadı; üslup tutarlılığı denetlenmedi.
- gu dizininde bu dalgadan önce var olan bazı satırlar Korece/Arapça karışık
  metin içeriyor (ör. `migration_health_banner_disable`); talimat gereği mevcut
  çevirilere dokunulmadı, yalnız yeni anahtarlar doğru Gucaratça yazıldı.
- Gradle/aapt derlemesi çalıştırılmadı; Android kaynak birleştirmesi denenmedi.
- Çevirilerin dilbilgisel kalitesi bağımsız bir gözle denetlenmedi.
