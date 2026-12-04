# i18n bci (Baoulé) — English leftover cleanup

## Başlangıç durumu

`reports/i18n-full-audit.md` bu dalda **yok** (`git log --all -- reports/i18n-full-audit.md` boş). Bu yüzden adaylar görevdeki tanımla yeniden çıkarıldı:

- Kaynak: `app/src/main/res/values/strings*.xml` (translatable="true")
- Hedef: `app/src/main/res/values-bci/strings*.xml`
- Ölçüt: aynı anahtar, İngilizceyle birebir aynı metin, uzunluk ≥ 20
- Sonuç: **868** aday (audit'teki ~423 sayısı bu tanımla doğrulanamadı; sayı rapor dosyası olmadığı için karşılaştırılamıyor).

## Yapılan

- 864 metin Baoulé'ye çevrildi. Teknik terimler (source, extension, chapitre, sauvegarde, modèle, OCR, API vb.) Fildişi Sahili kullanımına uygun biçimde Fransızca bırakıldı; marka adları korundu.
- Yer tutucular (`%1$s`, `%d`, `%1$d%%`) ve XML etiket/kaçışları (`&amp;`, `&gt;`, `\"`, `\n`, CDATA) aynen korundu.
- Değişiklik yalnız `values-bci/strings*.xml` dosyalarında; yeni dosya açılmadı, `plurals.xml`, `constants.xml`, `translatable="false"` girdiler dokunulmadı.

## İstisnalar (birebir aynı bırakılanlar)

1. `reader_translation_paddle_model_url_default` — indirme URL'si (teknik).
2. `extension_repository_url_hint` — örnek URL (teknik).
3. `import_backup_supported_apps_summary` — yalnız uygulama/marka adları (Mihon, Komikku, Aniyomi, Anikku, Animiru, Venera).
4. `extensions_summary_pattern` — yalnız marka + sayı formatı (Mihon/Aniyomi/IReader).

## Doğrulama

- Aynı eşleştirme komutu tekrar çalıştırıldı: birebir aynı kalan ≥20 karakter metin **4** (hepsi yukarıdaki istisnalar).
- Değişen 864 anahtarın tamamında `%` sayısı İngilizceyle aynı; `%%` ve `%1$s`/`%d` sırası korundu.
- Tüm `values-bci/*.xml` dosyaları .NET XML ayrıştırıcısıyla **OK**; `<string>`/`</string>` sayıları dengeli, `</resources>` mevcut.
- Çevirilerde kaçışsız apostrof, baştaki `@`/`?`, ham `&` veya `<` yok.

## Not

Çeviriler sade Baoulé kalıpları + Fransızca teknik terimlerle yazıldı; mevcut `values-bci` dosyalarındaki karışık/İngilizce kalıntı metinlerin yerini aldı. Anadil düzeyinde editoryal kontrol yapılmadı.
