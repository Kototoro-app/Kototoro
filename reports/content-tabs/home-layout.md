# Ana sayfa genişlikleri ve yatay raf kaydırma

Branch: `fix/desktop-home-layout` · Worktree: `wt-home` · Taban: `249b95f85`
Kapsam: `core-ui/.../core/ui/home/HomeScreenLayout.kt` + ortak kaydırma yardımcısı
(`core-ui/.../core/ui/gestures/MouseDragScroll.kt`). `DesktopHomePanel.kt` değiştirilmedi.

## 1. Envanter (önce)

| Bölüm | Yerleşim | Genişlik kaynağı |
|---|---|---|
| Hero carousel | `DesktopHomePanel.kt:145-170` → `HomeHeroPager` | `HomeHeroCard.kt` kart + `homeHeroCardWidth` (`HomeUi.kt:112-122`); `HomeScreenLayout.kt:105` `widthIn(max = contentWidth)`, masaüstünde `null` → tam pane |
| History rafı | `DesktopHomePanel.kt:205-220` `LazyRow` | `HomeScreenLayout.kt:92` eski `weight(0.62f)` kolonu |
| Updates rafı | `DesktopHomePanel.kt:225-272` `LazyRow` (sayfa başına 2 satır) | aynı `weight(0.62f)` kolonu, içeride `BoxWithConstraints` sayfa genişliği |
| Recommendations rafı | `DesktopHomePanel.kt:303-355` `LazyRow` | aynı `weight(0.62f)` kolonu |
| Quick access ızgarası | `HomeUi.kt:332-397` `HomeQuickActionsGrid` | `HomeScreenLayout.kt:93` eski `weight(0.38f)` kolonu; ızgara kendi içinde `fillMaxWidth` + eşit `weight(1f)` karo |

Ortak kabuk: `HomeScreenLayout.kt:71-84` `BoxWithConstraints` → `LazyColumn`
(`widthIn(max = contentWidth)` yalnız `contentMaxWidth != null` iken), yatay boşluk 12 dp
(`HomeScreenHorizontalPadding`), bölüm aralığı 4 dp (`HomeScreenSectionGap`), kolon arası 24 dp.

## 2. Kök neden (ölçüyle)

`DesktopHomePanel.kt:132` `contentMaxWidth = null` veriyor; `HomeScreenLayout.kt:70` bu yüzden
`contentWidth = null`, `LazyColumn` tam pane genişliğinde. Yani 1200 dp okuma sınırı devrede değil.
İçeriği ortada kesen şey `contentMaxWidth` ya da `widthIn` değil, **`HomeScreenLayout.kt:92-93`
satırlarındaki sabit `0.62f / 0.38f` ağırlık dağılımı**:

- Pane `P` için satır genişliği `P - 2×12`, iki kolonun paylaştığı alan `P - 24 - 24`.
- Rafların sağ kenarı: `12 + 0.62 × (P - 48)`.
- `P = 2000 dp` için: `12 + 0.62 × 1952 = 1222 dp` → pencerenin %61'i. Ekran görüntüsündeki
  ~1230 px bu değerle örtüşüyor. Quick access kolonu `0.38 × 1952 = 742 dp` alıyor; raflar
  pencerenin yarısında bitiyor, sağda ayrı kolon duruyor.
- `contentMaxWidth = 1200` olan Android'de aynı oran 0.62×1152 ≈ 714 dp'ye denk geldiği için
  sorun görünmüyor; oran pane büyüdükçe birlikte büyüyor.

## 3. Değişiklik

`HomeScreenLayout.kt:89-110` (`item(key = "home_highlights")`):

- `contentMaxWidth != null` (Android / kısıtlı host): eski `0.62f / 0.38f` ağırlıkları **birebir**
  korundu (mevcut oran testi `SharedHomeScreenTest` bozulmaz).
- `contentMaxWidth == null` (masaüstü tam pane): raflar `weight(1f)` ile kalan tüm genişliği alır;
  quick access kolonu `min(pane, HomeContentMaxWidth) × 0.38f` ile 1200 dp sınırındaki genişliğinde
  (= 456 dp) sabitlenir. Yeni dp uydurulmadı; mevcut `HomeContentMaxWidth` ve mevcut `0.38` payı
  kullanıldı. Böylece pencere büyüdükçe ızgara karo boyutu şişmez, raflar genişler.
- `Row`'a açık `fillMaxWidth()` eklendi (ağırlıklı çocuklarla zaten doluyordu; niyet açık yazıldı).

Ölçüm (dp, 12 dp yatay dolgu ve 24 dp kolon aralığı dahil):

| Pane | Rafların sağ kenarı (önce) | (sonra) | Quick access (önce → sonra) |
|---|---|---|---|
| 1260 | 763 | 768 | 461 → 456 |
| 2000 | 1222 | 1508 | 742 → 456 |
| 2560 | 1569 | 2068 | 954 → 456 |

`1260`'ta sonuç pratikte aynı; asıl kazanç geniş pencerede (%61 → %75-81). İki kolon birlikte
içerik bandını doldurup sayfanın sağ kenarına yaslanır; rafların görünüm alanı quick access
kolonunun sol kenarında biter (iki kolonlu düzen korundu). Quick access'i rafların altına almak
"tek sağ hiza"yı birebir verirdi ama 9 karolu ızgara tam genişlikte ~200 dp'lik tek sıraya
yayılacağı için yapılmadı.

## 4. Yatay raflar ve kaydırma

Raflar zaten `LazyRow` + `mouseDragScroll(state, Orientation.Horizontal)`:
`DesktopHomePanel.kt:212` (history), `:249` (updates), `:343` (recommendations); sürükleme
`DesktopHomeMouseGesturesTest` ile korunuyor. Eksik olan fare tekerleğiydi: tekerlek dikey
olay ürettiği için yatay rafı döndürmüyordu.

`MouseDragScroll.kt:26-132`: yatay yön için ikinci bir `pointerInput` eklendi.
`PointerEventPass.Initial` ile tekerlek önce rafa yazılır; `scrollDelta.y + scrollDelta.x`
48 dp'lik adımla rafın kendi eksenine çevrilir. Rafın başındayken/sonundayken olay tüketilmez,
böylece tekerlek sayfayı dikey kaydırmaya devam eder. Dikey kullanımlar (ana `LazyColumn`)
değişmedi; `48.dp` mevcut `DesktopScrollReader` tekerlek adımıyla aynı.

Kartların kesilmesi: raflar kaydırılabilir olduğundan kenarda yarım kalan kart sürükleyerek veya
tekerlekle tam görünür hale getirilir; raf görünüm alanı artık çok daha geniş olduğu için kesme
pencere ortasında değil, quick access kolonunun başında oluşur.

## 5. Davranış ve test etiketleri

- Bölüm başlıkları (`History 5 →`, "Tümünü gör" bağlantıları), kart tıklamaları ve
  `home-history*`, `home-update*`, `home-recommendation*`, `home-quick-access`, `home-quick:0..8`,
  `home-scroll` etiketleri değişmedi; `DesktopHomePanel.kt`'ye dokunulmadı.
- `HomeScreenLayout.kt` içindeki `testTag(` sayısı: önce 3, sonra 3 (`home-scroll`,
  `home-highlights` ×2).

## 6. Doğrulanmayan

- Derleme/test çalıştırılmadı (görev talimatı: CI'da). `scrollDelta`/`PointerEventType.Scroll`
  ortak kodda mevcut (`StableAnchoredSheetLayout.kt:49,473`), ancak yeni tekerlek yolunun gerçek
  masaüstü olaylarıyla davranışı ve `MouseDragScroll` imzasının tüm çağrı yerleri derlenerek
  doğrulanmadı.
- Görsel/ekran görüntüsü doğrulaması yapılmadı; genişlikler yukarıdaki aritmetikle hesaplandı.
