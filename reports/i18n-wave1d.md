# i18n wave 1d — ar, fa, ckb, iw, hi, bn

Branch: `i18n/w1d` · Worktree: `wt-td` · Kaynak: `app/src/main/res/values/*.xml`

## Sonuç

| Dil | Önce eksik | Eklenen | Kalan eksik |
|---|---|---|---|
| ar | 420 | 420 | 0 |
| fa | 448 | 448 | 0 |
| ckb | 450 | 450 | 0 |
| iw | 450 | 450 | 0 |
| hi | 444 | 444 | 0 |
| bn | 450 | 450 | 0 |
| **Toplam** | **2662** | **2662** | **0** |

Tüm anahtarlar İngilizcede bulundukları dosyaya eklendi (`strings.xml`, `constants.xml`).

## Yöntem

- Eksikler `comm -23` ile çıkarıldı, her dil için anahtar→dosya eşlemesi yapıldı.
- Çeviri, yer tutucu ve etiket doğrulaması yapan `i18n_translate` aracıyla üretildi (gemini).
- Çeviri üretimi geçici `i18n/w1d-fill` dalında yapıldı, sonuç `git merge --squash` ile tek commit'e indirildi; geçici dal silindi.

## Doğrulama

- `comm -23` (kaynak anahtarlar − hedef anahtarlar): altı dilde de **0**.
- `%` sayısı: yeni eklenen tüm anahtarlarda İngilizce ile birebir (0 uyuşmazlık; ar 393, fa 421, ckb 423, iw 423, hi 417, bn 423 strings.xml anahtarı + 27 constants anahtarı).
- Yer tutucu/etiket doğrulaması araç tarafından yapıldı; başarısız anahtar yalnız boş değerli `reader_translation_paddle_model_sha256_default` (elle boş string olarak eklendi) ve ar'da `tmdb` (elle `TMDB` olarak eklendi).
- XML well-formed: 12 dosyada 0 hata (PowerShell `[xml]`).
- Yinelemeli anahtar: 0.
- `</resources>` her dosyada mevcut.
- `translatable="false"` kaynak girdileri (marka adları, URL'ler, format kalıpları) İngilizce değeriyle ve aynı öznitelikle eklendi; marka adları çevrilmedi.
- Var olan çevirilere dokunulmadı (yalnız eksik anahtarlar eklendi).

## Notlar

- Üretim sırasında 60 sn'lik istemci zaman aşımı nedeniyle bazı çağrılar tekrar denendi; ckb/iw'de ikinci çağrı daha önce çevrilen 276 anahtarı yeniden yazdı (aynı model, içerik değişmedi).
- `reader_translation_paddle_model_sha256_default` kaynakta boş olduğu için çeviri aracı bunu atladı; boş string olarak elle eklendi.
