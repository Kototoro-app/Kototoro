# i18n — bci ve en-rGB dışında kalan İngilizce cümleler

Tarih: 2026-12-05 · Dal: `i18n/untranslated-rest` · Worktree: `wt-unt`
Kapsam: `bci` ve `en-rGB` hariç tüm `values-<tag>/strings*.xml`; `enm` dahil.

## Kanıt notu

Görevde kanıt olarak verilen `reports/i18n-full-audit.md` bu worktree'de
**BULUNAMADI** (ne çalışma ağacında ne git geçmişinde var). Bu yüzden sayılar
aynı ölçütle depodan yeniden üretildi. Aday ölçütü:

- `translatable="false"` olmayan `<string>`,
- değeri `values/strings*.xml` içindeki İngilizce değerle **birebir aynı**,
- uzunluk ≥ 20 karakter.

Bu ölçütle başlangıç toplamı **800** satır çıktı (audit'teki "enm 74, diğerleri
≤18" rakamı bu worktree'de doğrulanamadı; ham ölçüt biçim kalıplarını, marka
listelerini ve stil etiketlerini de sayıyor).

## Sonuç

- 65 gerçek dil tarandı (`ldrtl`, `night*`, `v*`, `sw*dp`, `w*dp` hariç).
- 62 dilde çeviri yapıldı; `fa`, `ja`, `zh` dillerinde çevrilebilir kalıntı yoktu.
- Toplam **460 satır** çevrildi, **65 dosya** değişti.
- Kalan **340** satırın tamamı istisna (aşağıda). Çevrilebilir İngilizce kalıntı: **0**.

| Dil | Başlangıç | Çevrilen | Kalan istisna |
|-----|-----------|----------|----------------|
| ab | 8 | 3 | 5 |
| ar | 7 | 4 | 3 |
| arq | 7 | 3 | 4 |
| arz | 8 | 3 | 5 |
| as | 10 | 4 | 6 |
| b+yue+Hant | 6 | 1 | 5 |
| be | 10 | 5 | 5 |
| bn | 9 | 3 | 6 |
| ca | 13 | 7 | 6 |
| ckb | 6 | 1 | 5 |
| cs | 11 | 6 | 5 |
| de | 9 | 4 | 5 |
| el | 10 | 5 | 5 |
| enm | 149 | 143 | 6 |
| es | 13 | 7 | 6 |
| et | 12 | 7 | 5 |
| eu | 10 | 6 | 4 |
| fa | 6 | 0 | 6 |
| fi | 12 | 7 | 5 |
| fil | 38 | 32 | 6 |
| fr | 11 | 6 | 5 |
| frp | 14 | 8 | 6 |
| got | 26 | 22 | 4 |
| gu | 8 | 2 | 6 |
| hi | 12 | 6 | 6 |
| hr | 8 | 3 | 5 |
| hu | 8 | 3 | 5 |
| in | 9 | 4 | 5 |
| it | 12 | 6 | 6 |
| iw | 7 | 2 | 5 |
| ja | 5 | 0 | 5 |
| jv | 15 | 9 | 6 |
| kk | 11 | 6 | 5 |
| km | 11 | 5 | 6 |
| ko | 8 | 2 | 6 |
| lt | 8 | 2 | 6 |
| lv | 8 | 3 | 5 |
| lzh | 36 | 31 | 5 |
| ml | 7 | 1 | 6 |
| ms | 10 | 5 | 5 |
| my | 10 | 4 | 6 |
| nb-rNO | 11 | 6 | 5 |
| ne | 11 | 5 | 6 |
| nl | 12 | 6 | 6 |
| nn | 11 | 6 | 5 |
| or | 8 | 2 | 6 |
| pa | 8 | 2 | 6 |
| pa-rPK | 9 | 3 | 6 |
| pl | 7 | 2 | 5 |
| pt | 8 | 2 | 6 |
| pt-rBR | 13 | 7 | 6 |
| ro | 13 | 7 | 6 |
| ru | 11 | 6 | 5 |
| si | 11 | 5 | 6 |
| sr | 6 | 1 | 5 |
| sv | 9 | 4 | 5 |
| ta | 6 | 1 | 5 |
| te | 9 | 3 | 6 |
| th | 8 | 3 | 5 |
| tr | 7 | 2 | 5 |
| uk | 7 | 2 | 5 |
| vi | 7 | 2 | 5 |
| zh | 3 | 0 | 3 |
| zh-rCN | 4 | 1 | 3 |
| zh-rTW | 3 | 1 | 2 |
| **Toplam** | **800** | **460** | **340** |

## Kalan 340 istisnanın dökümü

| Tür | Adet | Gerekçe |
|-----|------|---------|
| URL | 130 | `extension_repository_url_hint`, `reader_translation_paddle_model_url_default`; çevrilecek cümle değil |
| Marka listesi | 118 | `Mihon, Komikku, Aniyomi, Anikku, Animiru, Venera` (56) ve `Mihon %1$d · Aniyomi %2$d · IReader %3$d` (62); yalnız marka + yer tutucu |
| Çince kaynak metni | 61 | `novel_preview_body_secondary`: İngilizce taban dosyasında da Çince örnek paragraf duruyor; İngilizce kalıntısı değil |
| Teknik kalıp | 31 | `P%1$d [%2$s] %3$s\n%4$s`; çevrilecek sözcük yok |

## enm durumu

`enm` (Orta İngilizce) için 143 satır çevrildi. Kapalı sınıf sözcüklerde arkaik
biçim kullanıldı (`thou`, `thee`, `-eth`, `ben`, `fro`, `whan`, `nat`, `swyft`,
`errour`). Marka/teknik terimler (Kototoro, Anime4K, GPU Next, OCR, API, JSON,
JAR, MPV, SHA256, WebDAV) korundu. Tam arkaik karşılığı zorlanan yerlerde sade
modern İngilizce yazıldı; bu fark yukarıdaki "çevrilen" sayısına dahildir.
Ayrıca enm'deki CDATA'lı `video_mpv_conf_guide` metni de çevrildi.

## Doğrulama

Aynı eşleştirme komutu (birebir aynı, ≥20 karakter) yeniden çalıştırıldı:

```
REMAIN=0
```

- Yer tutucular: 460 değişikliğin her birinde `%1$s`, `%2$d`, `%d`, `%%`
  belirteçleri **aynı sırayla** korundu; `\n` ve `&amp;`/`&lt;`/`&gt;`
  varlıkları da korundu. Fark: **0**.
- UTF-8: değişen 65 dosyanın tamamı `iconv -f UTF-8 -t UTF-8` denetiminden
  geçti (ilk uygulamada Windows I/O katmanı bazı değerleri Latin-1 yazmıştı;
  dosyalar geri alınıp tümü bayt düzeyinde yeniden uygulandı).
- Kesme işareti: yeni değerlerdeki `'` karakterleri `\'` olarak kaçırıldı
  (ca, nl).
- `bci` ve `en-rGB` dosyalarına dokunulmadı; yeni dosya açılmadı;
  `constants.xml` değişmedi; `translatable="false"` içeren satır yok.

## Doğrulanmayanlar

- `aapt`/`xmllint` bu ortamda yok; XML derlemesi çalıştırılmadı. Yalnız yapısal
  kontrol yapıldı: her değişen satır tek `<string ...>...</string>`, yeni
  değerlerde kaçırılmamış `&`/`<`/`>` yok (CDATA hariç).
- `reports/i18n-full-audit.md` bulunamadı; audit'teki 74/≤18 rakamları
  doğrulanamadı.

## Ek: dil başına ilk 5 aday anahtar

- ab: `discord_rpc`, `chapter_d_of_d`, `reader_translation_task_bench_sampled`
- ar: `discord_rpc`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- arq: `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- arz: `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- as: `anime_offline_database`, `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`
- b+yue+Hant: `discord_rpc`
- be: `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- bn: `discord_rpc`, `reader_info_pattern`, `reader_translation_task_bench_sampled`
- ca: `video_enhancement_algorithm_fsr`, `anime_offline_database`, `discord_rpc`, `glass_material_fluent_accent_acrylic_base`, `pref_tablet_preview_style_apple_books`
- ckb: `book_notes_markdown_author`
- cs: `discord_rpc`, `anime_offline_database`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- de: `anime_offline_database`, `discord_rpc`, `welcome_ecosystem_video`, `episode_number_format`
- el: `anime_offline_database`, `discord_rpc`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- enm: `reader_spread_left_page`, `replace_rule_invalid`, `replace_rule_preview_hint`, `replace_rule_book_enabled`, `replace_rule_book_disabled`
- es: `video_enhancement_algorithm_fsr`, `anime_offline_database`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- et: `anime_offline_database`, `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`
- eu: `anime_offline_database`, `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`
- fi: `anime_offline_database`, `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`
- fil: `welcome_ecosystem_manga`, `card_progress_style_circular_badge`, `video_enhancement_fsr_sharpness`, `novel_dual_page_mode`, `anime_offline_database`
- fr: `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`, `reader_info_pattern`
- frp: `video_enhancement_algorithm_fsr`, `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`
- got: `app_update_source_github`, `app_update_source_gitcode`, `app_update_source_gitcode_summary`, `app_update_source_saved_summary`, `app_update_source_no_release`
- gu: `anime_offline_database`, `library_search_apply`
- hi: `anime_offline_database`, `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`
- hr: `discord_rpc`, `anime_offline_database`, `welcome_ecosystem_video`
- hu: `anime_offline_database`, `discord_rpc`, `panorama_settings_entry_summary`
- in: `anime_offline_database`, `welcome_ecosystem_novel`, `welcome_ecosystem_video`, `episode_number_format`
- it: `discord_rpc`, `anime_offline_database`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- iw: `discord_rpc`, `panorama_settings_entry_summary`
- jv: `discord_rpc`, `reader_translation_task_diag_render_bubble`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- kk: `anime_offline_database`, `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`
- km: `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- ko: `anime_offline_database`, `discord_rpc`
- lt: `discord_rpc`, `panorama_settings_entry_summary`
- lv: `discord_rpc`, `welcome_ecosystem_video`, `panorama_settings_entry_summary`
- lzh: `enable_all_sources`, `enable_all_sources_summary`, `all_sources_enabled`, `reader_chapter_toast`, `reader_chapter_toast_summary`
- ml: `reader_info_pattern`
- ms: `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `pref_tablet_preview_style_apple_books`, `welcome_ecosystem_novel`, `welcome_ecosystem_video`
- my: `anime_offline_database`, `discord_rpc`, `migration_selected_of`, `library_search_apply`
- nb-rNO: `anime_offline_database`, `discord_rpc`, `reader_translation_pipeline_mode_end_to_end_api`, `kitsu_episode_length_value`, `welcome_ecosystem_video`
- ne: `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`, `suggestions_header_title`
- nl: `anime_offline_database`, `discord_rpc`, `pref_tablet_preview_style_apple_music`, `pref_tablet_preview_style_apple_tv`, `welcome_ecosystem_video`
- nn: `anime_offline_database`, `discord_rpc`, `kitsu_episode_length_value`, `welcome_ecosystem_video`, `panorama_settings_entry_summary`
- or: `discord_rpc`, `library_search_apply`
- pa: `anime_offline_database`, `discord_rpc`
- pa-rPK: `glass_material_fluent_accent_acrylic_base`, `reader_info_pattern`, `reader_translation_task_bench_sampled`
- pl: `anime_offline_database`, `discord_rpc`
- pt: `anime_offline_database`, `pref_tablet_preview_style_apple_books`
- pt-rBR: `discord_rpc`, `anime_offline_database`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- ro: `video_enhancement_algorithm_fsr`, `discord_rpc`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `pref_tablet_preview_style_apple_books`
- ru: `discord_rpc`, `anime_offline_database`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`
- si: `discord_rpc`, `glass_material_cupertino_ultra_thin`, `glass_material_fluent_accent_acrylic_base`, `glass_material_fluent_accent_acrylic_default`, `glass_material_fluent_acrylic_default`
- sr: `panorama_settings_entry_summary`
- sv: `anime_offline_database`, `discord_rpc`, `pref_tablet_preview_style_apple_music`, `welcome_ecosystem_video`
- ta: `anime_offline_database`
- te: `anime_offline_database`, `discord_rpc`, `reader_info_pattern`
- th: `anime_offline_database`, `discord_rpc`, `panorama_settings_entry_summary`
- tr: `discord_rpc`, `welcome_ecosystem_video`
- uk: `anime_offline_database`, `glass_material_fluent_acrylic_default`
- vi: `anime_offline_database`, `welcome_ecosystem_video`
- zh-rCN: `interface_style_material3_expressive`
- zh-rTW: `reader_info_pattern`
