# Masaüstü i18n eksik anahtar doldurma

Tarih: 2026-12-04 · Dal: `i18n/desk`

## Kapsam

Yalnızca dört hedef dosya değişti; `desktop-strings.properties` ve `desktop-strings_zh-CN.properties` dosyalarına dokunulmadı.

| Dosya | Eklenen anahtar | Kalan eksik | `=` satır artışı | Bozuk/silinen satır |
|---|---|---|---|---|
| desktop-strings_es.properties | 71 | 0 | +71 | 0 |
| desktop-strings_pt-BR.properties | 71 | 0 | +71 | 0 |
| desktop-strings_ru.properties | 71 | 0 | +71 | 0 |
| desktop-strings_tr.properties | 71 | 0 | +71 | 0 |

## Yöntem

1. `comm -23` ile İngilizce anahtar kümesi her hedefle karşılaştırıldı; dört dilde de 71 eksik çıktı.
2. Her eksik anahtar, İngilizce dosyadaki sırasına göre, kendisinden önceki ve hedefte var olan anahtarın hemen altına eklendi. Hiçbir dilde çapa anahtarı boş kalmadı.
3. Değerler mevcut dosyalardaki terimlerle uyumlu çevrildi (ör. ru "Воспроизвести", "декодер"; tr "ön ayar"; pt "predefinição"; es "preajuste", "decodificador").
4. Marka/teknik adlar korundu: Kototoro, TVBox, CMS, Legado, Material, iOS, mpv.

## Doğrulama (komut çıktısı)

- `comm -23 ... | wc -l` → es 0, pt-BR 0, ru 0, tr 0.
- `git diff --numstat` → her dosya `71 0` (71 ekleme, 0 silme).
- `grep -c '='` → dört dosyada 931 → 1002 (+71).
- Yinelenen anahtar (`uniq -d`) → 0; `=` içermeyen yeni satır → 0; satır sonu boşluk → 0.
- Yer tutucu sırası: 71 anahtar × 4 dil karşılaştırıldı, uyuşmazlık 0 (`%d`, `%1$s`, `%1$d` birebir ve aynı sırada).
- Türkçe dosya `iconv -f UTF-8 -t UTF-8` ile hatasız çözüldü; Türkçe karakterler bozulmadı.

## Şüpheli terimler

- ru `videoInfo.renderer` → "Средство отрисовки", ru `glass.title` → "Стеклянная отделка": projede önceden karşılığı yok, yaygın karşılık seçildi.
- es `visualPreset` → "preajuste", pt → "predefinição", tr → "ön ayar": mevcut dosyalarda bu anahtarın önceki çevirisi yoktu.

## Doğrulanmadı

- Uygulamanın çalışma zamanında bu anahtarları yüklediği (derleme/çalıştırma testi yapılmadı).
- Çevirilerin dilbilgisi açısından ana dili konuşuru tarafından onayı.
