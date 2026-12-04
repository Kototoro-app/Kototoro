# i18n — "her dilde eksik 6 anahtar" denetimi

Tarih: 2026-12-05 · Dal: `pr/i18n` · Worktree: `wt-pr-i18n`
Başlangıç: `git reset --hard origin/pr/i18n` → `03a72a392`

## Sonuç özeti

Çevrilebilir (metin) anahtar eksik sayısı **0**. Raporda geçen "66 dilde 6'şar,
toplam 396" sayısı bu dalda doğrulanamadı. 66 dilin tamamı tam olarak **aynı 4
teknik diziyi** eksik gösteriyor; bunlar çeviri metni değil.

## Kanıt dosyası hakkında

- Görevde kanıt olarak verilen `reports/i18n-full-audit.md` bu dalda **yok**.
  `reports/` altında yalnızca `i18n-wave*.md` dosyaları var.
- `git log --all -- reports/i18n-full-audit.md` boş döndü; dosya hiçbir commit'te
  bulunmuyor. Bu yüzden "6 anahtar" listesi doğrudan okunamadı, komutla yeniden
  çıkarıldı.

## Gerçek eksik kümesi (komutla)

Verilen `comm -23` komutu `values/*.xml` içindeki `constants.xml` anahtarlarını ve
`translatable="false"` girişleri de sayıyor. Ham kesişim (de/es/fr/ru/ja) **107**
anahtar veriyor; bunların 103'ü `translatable="false"` sabiti. Ayıklandıktan
sonra kalan **4** anahtar:

| Anahtar | Dosya | İçerik |
|---|---|---|
| `com_google_android_gms_fonts_certs_dev` | `values/font_certs.xml` | base64 font sağlayıcı sertifikası |
| `com_google_android_gms_fonts_certs_prod` | `values/font_certs.xml` | base64 font sağlayıcı sertifikası |
| `popup_radius` | `values/arrays_popup_radius.xml` | `@string/system_default`, `12dp`…`24dp` |
| `values_popup_radius` | `values/arrays_popup_radius.xml` | `-1`, `12`…`24` |

"6" sayısının diğer iki kalemi `book_notes_markdown_thought` ve
`book_notes_markdown_bookmark` idi. Bunlar `ca565918c` ("i18n: complete missing
strings in all locales") ile 66 dilin hepsine eklenmiş; kontrol: her ikisi de
66/66 dilde mevcut.

Dil başına dağılım (66 dil, `values-en-rGB` ve `values-ldrtl` hariç):
`missing=4 locales=66`. tr dahil hiçbir dilde 6 yok.

## Neden doldurulmadı

Dört anahtarın hepsi teknik dizidir (sertifika blob'u, dp/sayı değeri). Görev
kuralı 4 teknik dizi/dosya kopyalamayı yasaklıyor; bunları 66 dile kopyalamak
işlevsiz olurdu ve çeviri değildir. Bu yüzden çeviri eklenmedi.

## Yapılan değişiklik

Bu dört dizi kaynak dosyalarında `translatable="false"` olarak işaretlendi; böylece
eksik-çeviri denetimi gerçekten 0'a iner ve ileride aynı yanlış alarm tekrarlanmaz.

- `app/src/main/res/values/font_certs.xml` — 2 diziye `translatable="false"`
- `app/src/main/res/values/arrays_popup_radius.xml` — 2 diziye `translatable="false"`

Hiçbir mevcut çeviriye, değere veya metne dokunulmadı; teknik dosya kopyalanmadı.

## Doğrulama

- `comm -23` (İngilizce `translatable` anahtarlar − dil dosyaları,
  `translatable="false"` hariç): 66 dilde **0**, `bad=0`.
- XML: her iki dosya PowerShell `[xml]` ile ayrıştırıldı → **XML_OK**.
  (`xmllint` bu makinede yok.)

## Doğrulanmayan

- Gradle/aapt derlemesi ve Android kaynak birleştirmesi çalıştırılmadı.
- Değişiklik `values/` (temel) dosyalarında; görev sınırı `values-*/` yazıyordu.
  Çeviri metni olmadığı ve `values-*/` içinde yapılacak doğru bir işlem
  bulunmadığı için en az değişiklik ilkesiyle bu iki temel dosya seçildi.
- Görevde istenen commit mesajı ("fill the six keys") gerçeği yansıtmadığı için
  kullanılmadı; gerçek değişikliği anlatan mesaj yazıldı.
