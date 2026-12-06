# i18n dalga 1e — in, vi, th, nl, sv, hu

Tarih: 2026-12-04 · Dal: `i18n/w1e` · Worktree: `wt-te`

## Kapsam

| Dil | Önce eksik | Eklenen | Kalan |
|-----|-----------|---------|-------|
| in (Endonezce) | 445 | 418 | 0 |
| vi (Vietnamca) | 444 | 417 | 0 |
| th (Tayca) | 447 | 420 | 0 |
| nl (Hollandaca) | 450 | 423 | 0 |
| sv (İsveççe) | 448 | 421 | 0 |
| hu (Macarca) | 445 | 418 | 0 |

Toplam eklenen çeviri: **2517 string** (hepsi `strings.xml`).

## Not: constants.xml

Her dilde eksik listesinin 27 kalemi `constants.xml` içindeki `translatable="false"`
yapılandırma değerleridir (istemci kimlikleri, URL'ler, sync authority). Bu anahtarlar
**çevrilmez ve dil dizinine kopyalanmaz**: ilk turda yapılan kopya geri alındı, altı
dilde de dosya yok. Dil dizini yalnızca çevrilebilir stringleri taşır; sabitler tek
kaynaktan (`values/constants.xml`) gelir.

## Doğrulama

- `comm -23` kalan eksik: `translatable="false"` hariç altı dilde de **0**.
  Sabitler dahil sayılırsa dil başına 27 kalır; bu 27 anahtar `values/constants.xml`
  kümesiyle birebir aynıdır (27 = 27, fark küme boş).
- Yer tutucular: tüm dillerde 4688 string için `%` biçim belirteçleri (sıra dahil)
  İngilizceyle karşılaştırıldı → **sorun yok**.
  Tek istisna `hu/migration_selected_of` (`%2$d/%1$d`): bu satır bu dalgadan önce
  vardı (`git show HEAD:...`), dokunulmadı.
- `%` sayısı: eklenen her anahtar için İngilizceyle aynı.
- XML: altı `strings.xml` PowerShell `[xml]` ile ayrıştırıldı → **6/6 geçerli**;
  her dosyada tek `</resources>`.
- `&amp;`, `&lt;`, CDATA (`breadcrumbs_separator`) ve marka adları korundu.

## Doğrulanmayan

- Gradle/aapt derlemesi çalıştırılmadı; Android kaynak birleştirmesi denenmedi.
- Çevirilerin dilbilgisel kalitesi bağımsız bir gözle denetlenmedi.
