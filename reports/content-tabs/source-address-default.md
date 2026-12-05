# Kaynak adresi alanı varsayılanı

Dal: `fix/desktop-source-address-default` · taban HEAD `249b95f85` · iş worktree: `wt-addr`

## Önce

- Alanın başlangıç değeri yalnız depolanan `domain_override` değeriydi: `stored = address.node.value` ve
  `mutableStateOf(stored)` (`DesktopSourcePreferences.kt:152-153`). Override yoksa alan boş açılıyordu.
- Mihon tarafında düğüm varsayılanı da boştu: `HostDomain.node` `value = Text(stored)`,
  `defaultValue = Text("")` (`HostDomain.kt:93-94`). Varsayılan adres yalnız alt metinde host olarak geçiyordu.
- Reset düğmesi `text = ""` yapıp `domain_override`'ı siliyordu (`DesktopSourcePreferences.kt:204-209`),
  yani sıfırlamadan sonra alan yine boş kalıyordu; kullanıcının gördüğü davranış buydu.
- Parser kaynaklarının `config:domain` düğümü zaten `ConfigKey.Domain.defaultValue`'yu taşıyordu
  (`ParserPreferences.kt:290-293`), ama masaüstü alanı bunu yalnız `placeholder` olarak kullanıyordu
  (`DesktopSourcePreferences.kt:169-171`).

## Sonra

- **Başlangıç:** alan `stored.ifEmpty { fallback }` ile açılıyor; override varsa o, yoksa kaynağın bildirdiği
  varsayılan adres yazılı (`DesktopSourcePreferences.kt:154-158`). Varsayılan yoksa (aşağıdaki koşullar) alan
  eskisi gibi boş kalır.
- **Reset:** `text = fallback` yapılıyor ve reset eylemi gönderiliyor; `domain_override` siliniyor, alan
  varsayılan adresle dolu kalıyor (`DesktopSourcePreferences.kt:211-219`).
- **Kaydet:** alan boşsa veya `fallback` ile aynıysa override **yazılmıyor**, reset düğümü varsa Action
  gönderilip değer siliniyor ve alan varsayılana dönüyor; farklıysa `normalizeAddress` ile doğrulanıp yazılıyor
  (`DesktopSourcePreferences.kt:190-207`). Karşılaştırma büyük/küçük harf duyarsız.
- Alt metin `settings_source_address_summary` aynı bırakıldı ("Boş bırakırsan kaynağın varsayılanı kullanılır"
  hâlâ doğru: alanı boşaltıp kaydetmek varsayılana döner); yeni çeviri anahtarı eklenmedi.
- testTag'ler korundu: `source-address-field`, `source-address-save`, `source-address-reset`.

## Varsayılan adres kaynağı

| Kaynak türü | Alan | Yer |
|---|---|---|
| Mihon/Aniyomi eklentisi | `HostDomain.state().original` (eklentinin `getBaseUrl()` sonucu), `https://host[:port]` biçimine indirgenir | `source-host/.../HostDomain.kt:100-106` (`defaultAddress`), `HostDomain.kt:96` |
| Parser (Kotatsu/Tsuki dahil) | `ParserPreferences.node` → `ConfigKey.Domain.defaultValue` | `parser-host/.../ParserPreferences.kt:290-293` |

- `defaultAddress` yalnız şeması `https` olan ve host'u bulunan adresi döndürür; aksi hâlde boş dize döner,
  alan boş kalır (karar tablosundaki "API yoksa boş bırak" dalı). Alandan `http://` değer geçirilseydi
  `normalizeAddress` zaten reddederdi; bu yüzden gösterilen varsayılan her zaman kaydedilebilir biçimde.
- Port korunur (`https://host:8443`), path/query atılır: `HostDomain.rewrite` zaten yalnız host+port'u
  değiştirip eklentinin path'ini koruyor (`HostDomain.kt:136-145`).
- `HostDomain.node` düğümü masaüstü ve iOS tarafından paylaşılıyor; iOS Swift kodunda `defaultValue` okuyan
  bir kullanım `grep` ile bulunamadı (aşağıya bakın).

## Doğrulama

- `git diff --stat`: 2 dosya, +23/−6 (ayrıntı commit'te).
- Başlangıç değeri: `stored.ifEmpty { fallback }` (`DesktopSourcePreferences.kt:158`); `fallback` düğümün
  `defaultValue`'sundan (`:157`), Mihon'da `HostDomain.kt:96`, parser'da `ParserPreferences.kt:291-293`.
- Reset sonrası alan: `text = fallback` (`DesktopSourcePreferences.kt:213`), ardından `onReset()`
  `domain_override`'ı siliyor (`HostDomain.update` Action dalı, `HostDomain.kt:113-125`).
- Save varsayılana eşitse: `value.equals(fallback, ignoreCase = true)` dalı `onReset()` çağırıyor, `onSave`
  çağrılmıyor (`DesktopSourcePreferences.kt:194-197`).
- testTag'ler: `grep -n "testTag(\"source-address" DesktopSourcePreferences.kt` → field/save/reset üçü de yerinde.

## Doğrulanmayanlar

- **Derleme ve test çalıştırılmadı** (görev gereği CI'da). Kotlin derleyicisi bu değişikliklerle çalıştırılmadı.
- **Uçtan uca denenmedi**: gerçek bir Mihon eklentisi veya parser ile kaynak ayarları ekranı açılıp Reset'e
  basılmadı; davranış kod okumasına dayanıyor.
- **iOS etkisi**: `HostDomain` düğümü iOS ile ortak; Swift tarafında `defaultValue` okuyan kod `grep` ile
  bulunamadı, ama iOS arayüzünün bu düğümü nasıl çizdiği bu çalışmada görülmedi.
- Parser varsayılanı `ConfigKey.Domain` için boş olan kaynaklarda alan boş kalır (beklenen, karar tablosu).
