# i18n dalga 2b — ca, el, en-rGB, enm, et, eu, fi

Tarih: 2026-12-04 · Dal: `i18n/w2b` · Worktree: `wt-w2b`

## Kapsam

| Dil | Önce eksik (çevrilebilir) | Eklenen string | Eklenen plural | Eklenen array | Kalan |
|-----|--------------------------|----------------|----------------|---------------|-------|
| ca (Katalanca) | 394 | 394 | 4 | 1 | 0 |
| el (Yunanca) | 393 | 393 | 4 | 1 | 0 |
| en-rGB (İngiliz varyantı) | 394 | 394 | 4 | 1 | 0 |
| enm (Orta İngilizce) | 394 | 394 | 4 | 1 | 0 |
| et (Estonca) | 393 | 393 | 4 | 1 | 0 |
| eu (Baskça) | 394 | 394 | 4 | 1 | 0 |
| fi (Fince) | 393 | 393 | 4 | 1 | 0 |

Toplam eklenen: **2755 string + 28 plural + 7 string-array = 2790 kayıt**.
`git diff --stat`: 14 dosya, 2899 satır eklendi (blok biçimlendirmesi dahil).

- `en-rGB`: eksik anahtarlar İngilizce değeriyle eklendi (İngiliz yazımı korundu).
- `enm`: mevcut dosyanın arkaik üslubu (þ, -eth, "capitle", "spryng", "lefsome") sürdürüldü.
- Zorunlu beş anahtar her dilde bir kez eklendi: `chapters_missing`, `chapter_words_count`,
  `chapter_pages_count` (strings.xml içinde, İngilizceyle aynı yerde), `external_import_result_duplicates`
  (`plurals.xml`), `pref_huggingface_mirror_values` (`strings.xml`, değerler `native`/`hf_mirror`).
  Quantity'ler İngilizceyle birebir: yalnız `one` ve `other`.
- `cloudflare_strategies` ve `pref_huggingface_mirror_entries` dizileri bu dillerde zaten vardı
  (el/et/eu/fi/enm/en-rGB/ca); yeniden eklenmedi, çevrilmiş hâlleri korundu. Yalnız eksik olan
  `pref_huggingface_mirror_values` eklendi.

## constants.xml

Yedi dilde de `constants.xml` yok; 27 sabit anahtar (URL, istemci kimliği, sync authority)
kopyalanmadı. `values/constants.xml` tek kaynak olarak kaldı.

## Doğrulama (komut çıktısıyla)

- Çevrilebilir eksik anahtar: 7 dilde de **0** (bayt-güvenli awk karşılaştırması; emoji içeren
  `book_notes_markdown_*` satırlarında sed artefaktı elendi).
- Yer tutucular: `%n$s/%n$d` dizisi ve sırası İngilizceyle aynı → 7 dilde 0 uyuşmazlık.
  `%` toplam sayısı da aynı (kalan tek fark aşağıdaki mevcut çevirilerde).
- XML: 14 dosyanın tamamı PowerShell `[xml]` ile ayrıştırıldı, hata yok.
- Yinelenen `<string name>` / `<plurals name>`: 7 dilde 0.
- Her iki dosya türü `</resources>` ile bitiyor; yeni dosya oluşturulmadı.
- Kaçışsız kesme işareti (`'`): eklenen bloklarda 0.

## Dokunulmayan mevcut hatalar (bu dalganın kapsamı dışında)

- `ca`: `card_progress_percent_read` ve `card_progress_percent_left` çevirilerinde `% r` / `% l`
  yer değiştirmiş (İngilizcede `% r`, Katalancada `% l`). Biçim dizesi hatası; düzeltilmedi.
- `et`: `migrate_confirmation` mevcut çevirisinde `%3$s` ve `%4$s` sırası değişmiş.
- `eu`: `percent_read` mevcut çevirisinde fazladan bir `%` var.
