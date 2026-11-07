<!--suppress SpellCheckingInspection -->
# Analiz — Sohbet ekranındaki kasma (jank): Liquid Glass dışındaki nedenler

- **Analiz edilen:** branch `arena/c23f5faa-metochat`, HEAD `2dbcf71` (taban `main`)
- **Tarih:** 2026-11-07
- **Talep:** "Mesajlaşma ekranı anlamsız derecede kasıyor. Durumu profesyonelce analiz et; component'lerin Liquid Glass kullanımı değiştirilemez, onun dışındaki performans sorunlarını bul; mimariyi (mesajları toplama/gösterme yöntemleri, coroutine'ler) de incele; profesyonel chat uygulamalarının çözümlerini ve best practice'leri araştır; çok detaylı bir rapor hazırla."
- **Sabit kısıt (kullanıcı tarafından):** `core:designsystem` içindeki Liquid Glass / Haze kullanımı, blur, shader, backdrop kaynağı ve component'lerin cam görünümü **dokunulmazdır**. Bu rapor bu konuda hiçbir değişiklik önermez (bkz. §11).
- **Bu belgenin kapsamı:** araştırma ve teşhis raporu. Üretim kodu değiştirilmedi; öneriler §7–§8'de taslak olarak verilmiştir.
- **Dürüst sınır / kanıt düzeyi:** Bu sandbox'ta JDK, Android SDK, emülatör veya fiziksel cihaz yoktur. Dolayısıyla **çalışma zamanı ölçümü (frame time, recomposition sayısı, trace) yapılmamıştır**. Bulgular: (a) depodaki 1.511 Kotlin dosyasının statik okuması, (b) `PROJECT_RULES.md` §12 ve ADR'lerle çapraz kontrol, (c) vendor dokümanları ve kamuya açık mühendislik yazıları. Her bulguda "kesin kod gerçeği" ile "ölçülmesi gereken etki" ayrı belirtilmiştir. Ölçüm planı §9'dadır.

---

## 1. Yönetici özeti

### 1.1 Tek cümlelik teşhis

> Kasma, cam efektinden değil; **küçük bir olayın (bir mesaj, bir okundu imi, bir yazıyor sinyali, bir upload yüzdesi) tüm yüklü mesaj geçmişini baştan üreten bir "invalidation fan-out" zincirini tetiklemesinden** kaynaklanıyor. Zincirin sonunda `LazyColumn` DSL'i, ekranda görünen 8–12 satır yerine **yüklü N satırın tamamı için** yeni item descriptor'ı ve yeni lambda üretiyor. N büyüdükçe maliyet doğrusal (pratikte daha kötü) artıyor; bu yüzden kasma "anlamsız" görünüyor: ekranda hiçbir şey değişmese bile liste yeniden kuruluyor.

### 1.2 Üç katmanlı kök neden

| Katman | Sorun | Sonuç |
| --- | --- | --- |
| **Veri / coroutine** | `combine(...)`'ler yalnızca "tetikleyici" olan akışları da UI state'e bağlıyor; `distinctUntilChanged` yanlış yerde; `flatMapLatest` içinde tüm timeline yeniden açılıyor (decrypt) ve `buildChatItems` tüm satırları yeniden üretiyor | 1 olay → 4–6 ayrı **O(N)** geçiş |
| **State / UI** | 50 alanlı tek `ChatUiState`, tek `collectAsStateWithLifecycle`, ekranın tamamı tek recomposition scope'u; `Set<String>` gibi unstable parametreler | Her küçük state değişimi → tüm `ChatScreen` ağacı |
| **Lazy layout** | `items.forEachIndexed { item(key=…) { … } }` — `items()` yerine satır başına `item()`; her satırda `animateItem`, `onGloballyPositioned`, 3 `AnimatedVisibility`, `rememberTransition`, `pointerInput` | DSL O(N), görünen satırların tamamı her invalidation'da yeniden compose/layout |

Buna **sınırsız büyüyen pencere** (`limit` her "daha eski" yüklemesinde +50, `MAX_STORED = 1_000` sadece ekran terk edildiğinde kırpılıyor) ve **her realtime sinyalinde tam refresh + tam tablo taraması** ekleniyor.

### 1.3 Öncelik haritası

| ID | Öncelik | Başlık | Katman | Tahmini etki | Çaba |
| --- | --- | --- | --- | --- | --- |
| F01 | **P0** | `forEachIndexed { item {} }` yerine tek `items()` aralığı | Compose | Çok yüksek | Düşük–Orta |
| F02 | **P0** | Monolitik `ChatUiState` → bölünmüş, bağımsız state akışları | State | Çok yüksek | Orta |
| F03 | **P0** | `messages` pipeline'ı her tetikleyicide tüm satırları yeniden kuruyor | Coroutine/Mimari | Çok yüksek | Orta |
| F04 | **P0** | `observeMessages` / `timeline` deduplikasyon eksikliği | Coroutine | Yüksek | Düşük |
| F05 | **P1** | Realtime refresh fırtınası: sinyal → 2 RPC + tam `storedKeys()` taraması | Veri/Ağ | Yüksek | Orta |
| F06 | **P1** | Sınırsız büyüyen mesaj penceresi (windowing yok) | Mimari | Yüksek (uzun sohbet) | Yüksek |
| F07 | **P1** | E2EE varsayılan: her emission'da tüm satır kimlikleri değişiyor | Domain/UI model | Yüksek | Orta |
| F08 | **P1** | Satır başına ağır composition + her layout'ta `boundsInRoot()` | Compose/Draw | Orta–Yüksek | Orta |
| F09 | **P2** | `Set<String>` (R-PERF-3 ihlali) + O(N) `indexOfFirst`/sayım işleri | Compose/State | Orta | Düşük |
| F10 | **P2** | Upload/download/audio progress tüm timeline'ı invalidate ediyor | Veri/State | Orta (medya gönderirken yüksek) | Orta |
| F11 | **P2** | Composition içinde O(N) bookkeeping + açılış cache'inde 2 tam kopya | Bellek/Main | Orta | Düşük–Orta |
| F12 | **P2** | Release'de R8 kapalı, Baseline Profile / Macrobenchmark / CI kapısı yok | Build/Ölçüm | Yüksek (algılanan jank) | Orta |
| F13 | **P3** | Presence/typing/online/visibility tek `combine` içinde → periyodik tam yeniden çizim | State | Düşük–Orta | Düşük |

### 1.4 İlk bakışta "doğru yapılmış" olanlar (korunmalı)

Rapor sadece eksikleri listelemiyor; aşağıdaki kararlar **endüstri standardıyla uyumlu** ve düzeltilirken bozulmamalı:

- `ChatItemUi` / `MessageItemUi` / `MessageBodyUi` `@Immutable` + `ImmutableList` kullanımı (`model/ChatItemUi.kt:44`, `ChatContract.kt:184`).
- Satırlarda **kararlı `key` ve `contentType`** var (`MessageList.kt:100–107`, `:360`). R-PERF-7 karşılanmış; eksik olan `items()` kullanımı (F01).
- `buildChatItems` `Dispatchers.Default` üzerinde (`ChatViewModel.kt:536`, `flowOn(mappingDispatcher)`) — R-PERF-8'in "ağır işi composable dışında yap" kısmı doğru.
- Composer metni `TextFieldState` içinde, ViewModel state'ine yazılmıyor (`ChatComposer.kt:137,189–195`, `ChatViewModel.kt:1413–1421`) — R-PERF-10.
- `derivedStateOf` ile `isScrolledUp` / `LoadMoreNearEnd` (`ChatScreen.kt:664`, `LoadMoreNearEnd.kt:33–39`) — R-PERF-6.
- `SharingStarted.WhileSubscribed(5_000)`, `Channel.BUFFERED` effect'ler, `collectAsStateWithLifecycle`, `conflate` edilmiş realtime sinyalleri (`SharedRealtimeChannels.kt:94–110`).
- Animasyon değerlerinin `graphicsLayer { }` / `drawBehind { }` içinde okunması (`MessageBubble.kt:286–291`, `ImageAlbum.kt:311`) — R-PERF-5 / R-MOT-4.
- `MediaDownloads` ince taneli `mutableStateMapOf` + progress kuantalama (`MediaDownloads.kt:62–93`) — doğru desen; F10'da bunun *timeline* tarafındaki karşılığı eksik.

Resmi Android rehberi tam da bu noktada uyarıyor: "recomposition sayılarına takılıp kalmayın; composable'ları **ucuz** yapın, sık değişen state okumalarını Layout/Draw fazına erteleyin, benchmark ile doğrulayın" [3](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/skill) [4](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/references/state-and-stability). Bu raporun önerileri "her recomposition'ı yok et" değil, **"N ile büyüyen işi viewport ile sınırla"** üzerine kurulu.

---

## 2. Kapsam, yöntem ve terminoloji

### 2.1 İncelenen dosyalar (katman katman)

| Katman | Dosyalar |
| --- | --- |
| UI ekranı | `feature/chat/impl/.../ui/ChatScreen.kt` (~1.200 satır), `ChatContract.kt`, `ChatViewModel.kt` (~2.630 satır / 133 KB) |
| Liste & satır | `ui/component/MessageList.kt`, `MessageBubble.kt`, `MessageBurst.kt`, `MessageArrivals.kt`, `MessageCallbacks.kt`, `MessageGestures.kt`, `component/bubble/*` (23 dosya) |
| Model üretimi | `ui/model/ChatItemsMapper.kt`, `ui/model/ChatItemUi.kt`, `ChatOpeningCache.kt` |
| Domain | `core/domain/.../SealedTimelineOpener.kt`, `core/domain/presence/...` |
| Veri | `core/data/message/OfflineFirstMessageRepository.kt` (1.886 satır), `core/data/paging/KeysetPager.kt`, `core/data/presence/SupabasePresenceRepository.kt`, `core/database/dao/MessageDao.kt` |
| Ağ | `core/network/message/SupabaseMessageRemoteDataSource.kt`, `core/network/realtime/SharedRealtimeChannels.kt`, `supabase/migrations/*messaging*.sql` |
| Build/kural | `PROJECT_RULES.md` §12, `compose-stability.conf`, `build-logic/.../KmpComposeConventionPlugin.kt`, `androidApp/build.gradle.kts`, `settings.gradle.kts` |
| İç referans | `docs/adr/0002`, `0004`, `0007`, `0010`, `0048`, `0060`, `docs/reviews/2026-10-25-e2ee-multidisciplinary-review.md` |

`feature/chat/impl/src/commonMain` toplamı **42.464 satır** Kotlin; tek `ChatViewModel` 133 KB. Bu ölçeğin kendisi bir performans hatası değildir ama F02/F03'ün (sorumlulukların tek yerde toplanması) neden kolay kaçırıldığını açıklar.

### 2.2 Kullanılan notasyon

- **N** = o an yüklü (paging penceresindeki) satır sayısı: `ChatUiState.items.size`. İlk açılışta 50 (`PAGE_SIZE`), her "daha eski" yüklemesinde +50 (`OfflineFirstMessageRepository.kt:1811`, `KeysetPager.kt:190–206`). Uzun bir oturumda 1.000'i aşabilir.
- **V** = ekranda gerçekten compose edilen satır sayısı (tipik 8–12 + prefetch).
- Sağlıklı bir chat listesinde maliyet **O(V)** olmalı; bugün birçok yerde **O(N)**, bazı yerde **O(N) + pahalı `equals`**.
- Frame bütçesi: 60 Hz → **16,67 ms**, 120 Hz → **8,33 ms** (`PROJECT_RULES.md` §12.3; ayrıca [14](https://segmentfault.com/a/1190000040866332/en) §4.1). 120 Hz cihazda 8 ms'lik bütçe, O(N) allocation + GC için çok küçüktür.

### 2.3 Referans alınan iç standartlar

| Kural | İçerik | İhlal |
| --- | --- | --- |
| R-PERF-3 | `List/Map/Set` composable parametresi olarak verilmez | **F09** |
| R-PERF-4 | Tüm UI modelleri `stable`, ekran composable'ları `restartable skippable` | F01/F09 (doğrulanmadı, raporlar kapalı) |
| R-PERF-7 | Lazy item'larda `key` + `contentType` | Karşılanmış (ama `items()` değil) |
| R-PERF-8 | Pahalı hesaplama composable içinde olmaz | Kısmen: `MessageList.kt:288–330` ve `ChatScreen.kt:774` ihlal |
| R-PERF-12 | Büyük ekranlar bağımsız skippable parçalara bölünür | **F02** |
| §12.3 | "Yeni mesaj → sadece yeni item + liste container; mevcut item'lar 0 recomposition", "yazıyor göstergesi → sadece gösterge", "scroll jank-free", Macrobenchmark + Baseline Profile + R8 | **F01–F12**, özellikle **F12** |

---

## 3. Bugünkü mimari: bir mesajın yolculuğu

### 3.1 Veri akışı (olduğu gibi)

```
Supabase trigger (messages_after_insert, reaction/edit/poll/membership trigger'ları)
   │  broadcast "messages_changed"  +  "conversations_changed" (inbox:<uid>)
   ▼
SharedRealtimeChannels.signals(...)  ── buffer(CONFLATED) ──┐
                                                            │
   ┌────────────────────────────────────────────────────────┘
   ▼
(1) OfflineFirstMessageRepository.observeMessages()   [:264–293]
      combine( watch(store), messageChanges, ballotRefresh, network.isOnline,
               e2ee.observeReadiness ) { result, _,_,_,_ -> result }   ← 5 akıştan BİRİ bile
      .mapLatest { openEncryptedPolls(...) }                              değişse aynı timeline
                                                                          yeniden emit edilir
   ▼
(2) watch(store) = channelFlow {                     [:1119–1149]
        combine(store.stored.filterNotNull(), store.outgoing) { timelineOf(...) }  ← O(N)
        store.pager.observe(changes, isOnline, …)   ← ayrı bir refresh motoru daha
             └─ collectLatest { refreshWithRetry → refreshLocked }        [:130–156, :228–232]
                   ├─ fetch(null, 50)             → get_messages RPC
                   ├─ applyFirstPage()            → local.storedKeys() TÜM satırlar [:245]
                   ├─ transactions.write { delete/upsert/paging_state }
                   └─ onRefreshed() → syncChanges() → fetchChanges RPC + applyChanges()
        }
   ▼
(3) MessageDao.observeNewest(conversationId, limit)  [:16–20]
      Room Flow → "SELECT * … LIMIT :limit" → N entity (her biri JSON içerik)
      .decoded()  → N satır map + MessageEntity.equals (JSON string karşılaştırması) [:1154–1170]
      window(...).distinctUntilChanged() → PagedList.equals → O(N) [:160–171]
   ▼
(4) ChatViewModel.timeline = flow{ observeMessages().collect{ emit } }.shareIn(replay=1)  [:417–424]
      ↳ dedup yok
   ▼
(5) ChatViewModel.messages = timeline.flatMapLatest {       [:488–542]
        combine(peerReadState, groupSenderNames, groupMentionNames,
                groupMembers, refreshTicks) { …              ← 5 tetikleyici daha
            sealedTimeline.openWithFailures(timeline)       ← O(N) decrypt/cache pass
            buildChatItems(timeline, …)                     ← O(N) tüm satırları yeniden üret
            openingCache.put(...)                           ← 2 tam kopya + map kopyası
        }
      }.flowOn(Dispatchers.Default).stateIn(...)
   ▼
(6) ChatViewModel.state = combine(conversation, messages, presenceHeader,
                                  isPeerTyping, screen) { ChatUiState(…50 alan…) }  [:569–645]
      ↳ viewModelScope (Main) üzerinde; stateIn
   ▼
(7) ChatDestination: val state by viewModel.state.collectAsStateWithLifecycle()  [:231]
      ChatScreen(state = state, …) → TEK recomposition scope'u                    [:351]
        ├─ availableMessageKeys = state.items.filterIsInstance…toSet()  O(N)      [:397]
        ├─ selectedMessageKeys  = …intersect(…)   → HER items değişiminde yeni Set [:403]
        ├─ unseenMessageCount(state.items, …)     O(N)                           [:774]
        └─ MessageList(…)
             ├─ rows = buildList { items.forEach { add(it.key) } }      O(N)      [:288]
             ├─ arrivals.publish(rows, …)                              O(N)      [:293, MessageArrivals.kt:36–45]
             ├─ unreadIndex = items.indexOfFirst { … }                 O(N)      [:298]
             ├─ LaunchedEffect(items, …) { bursts.update(items.mapNotNull{…}) } O(N) [:316]
             └─ LazyColumn { items.forEachIndexed { item(key, contentType) { … } } }
                                                         ↑ N ayrı interval + N content lambda [:352–403]
```

### 3.2 "Bir olay = kaç O(N) geçiş?" (statik sayım)

| Olay | Tetiklenen O(N) geçişler (en az) |
| --- | --- |
| Karşı taraftan 1 yeni metin mesajı | `observeMessages` combine (1) → `openEncryptedPolls` taraması (2) → `storedKeys()` tam tarama (3) → Room `observeNewest` + `decoded()` + `equals` (4,5,6) → `timelineOf` (7) → ikinci `observeMessages` emit'i (8) → `openWithFailures` (9) → `buildChatItems` (10) → `ChatUiState` (11) → `ChatScreen` O(N) yardımcıları (12–14) → `MessageList` O(N) bookkeeping (15–18) → **N item descriptor** (19) + görünen V satırın yeniden compose'u |
| 1 tepki (reaction) / okundu imi / grup üyesi cursor'ı | Aynı zincir; `conversations_changed` → `conversation` → `peerReadState` → F03 yeniden |
| 1 fotoğraf upload'ında %1 ilerleme | `store.updateOutgoing` → `watch` combine → yukarıdaki zincirin tamamı. **Bir upload ≈ 100 tam geçiş** (`OfflineFirstMessageRepository.kt:1355–1359`) |
| Realtime kanalı yeniden join / connectivity değişimi / E2EE readiness | `signals()` join emit + `combine` tetikleyicileri → aynı zincir, **veri değişmese bile** |
| Composer'da bir tuş vuruşu | Çoğunlukla izole (R-PERF-10 doğru); ancak URL tespiti `viewModelScope` Main'de çalışır ve link preview değişirse `localState` → `screen` → `state` → tüm ekran |
| Presence "son görülme" dakika tick'i | `presenceStatusFlow` → `presenceHeader` → `state` → tüm ekran (F13) |

Bu tablo, şikâyetin neden "anlamsız" olduğunu açıklar: **ekrandaki içerik değişmese de** zincir çalışır.

---

## 4. Bulgular

### F01 — `LazyColumn` DSL'i N ayrı `item()` çağrısıyla kuruluyor (P0)

**Konum:** `ui/component/MessageList.kt:338–403` (özellikle `:352` `items.forEachIndexed`, `:360` `item(key = row.key, contentType = row.contentType())`).

**Kod (mevcut):**
```kotlin
LazyColumn(state = listState, reverseLayout = true, contentPadding = contentPadding) {
    if (isPeerTyping) { item(key = KEY_TYPING, contentType = …) { … } }   // 1 item → sorun değil
    items.forEachIndexed { index, row ->                                   // ← N
        if (index == unreadIndex) {
            item(key = KEY_NEW_MESSAGES, contentType = …) { … }             // ← koşullu ekstra item
        }
        item(key = row.key, contentType = row.contentType()) {               // ← N ayrı interval
            val isArrival = remember(row.key) { arrivals.isArriving(row.key) }
            MessageBubble(
                modifier = rowAnimation(…),                                  // ← her satırda yeni Modifier zinciri
                onBubbleBounds = { bounds -> bursts.track(…) },              // ← her satırda yeni lambda
                …
            )
        }
    }
    if (loadOlderStatus != Idle) { item(key = KEY_LOADING_OLDER, …) { … } } // 1 item → sorun değil
}
```

**Mekanizma.**
1. `LazyListScope`, item'ları *interval* (index aralığı) olarak kaydeder. `items(list, key, contentType)` **tek bir interval** + 3 fabrika lambda'sı üretir; `item()` ise **her çağrıda bir interval + kendi key/contentType/content lambda'sı** üretir [19](https://dev.to/sivavishnu_r_1ee8971ed42d/lazycolumn-under-the-hood-lazylayout-slot-reuse-and-the-failure-modes-that-ship-to-production-d1d). Compose topluluğunda "for döngüsüyle tek tek `item()` eklemek" uzun listelerde donmaya yol açan bilinen bir hata olarak tanımlanır ve `items()`'ın tek interval olarak saklandığı için daha hızlı olduğu kabul edilir [22](https://www.reddit.com/r/androiddev/comments/1fzijqw/long_list_in_jetpack_compose_freeze_the_ui/).
2. DSL bloğu `MessageList` her recompose olduğunda **baştan çalışır**: N interval, N `key` lambda'sı, N `contentType` lambda'sı, N `content` lambda'sı, N `rowAnimation()` Modifier zinciri, N `onBubbleBounds` lambda'sı allocate edilir. Bu, `MessageList`'in *kendi* parametreleri değişmese bile (ör. `ChatScreen` yeniden compose olduğu için) olur.
3. Döngü içinde üretilen lambda'lar Compose compiler tarafından `remember` ile memoize edilemez (her iterasyonda farklı capture). Sonuç: görünen V satırın content lambda'sı **yeni kimlik** alır → satırlar skip edilemez, yeniden compose + layout + draw yapılır. Resmi rehberin "değişmeyen item'lar 0 recomposition" hedefi (`PROJECT_RULES.md` §12.3) böylece bozulur.
4. `rowAnimation()` bir `@Composable` fonksiyondur ve her satırda `MaterialTheme.motionScheme`, `LocalLayoutDirection`, `rememberMetoReduceMotion()`, `LocalDensity` okur. Resmi Android performans becerisi, lazy item içinde `CompositionLocal` okunmamasını, değerlerin **parent'ta bir kez** çözülüp parametre olarak geçirilmesini zorunlu kılar [3](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/skill). Ayrıca `Modifier.animateItem(...)` her satırda (silme/ekleme animasyonu için) bir animasyon node'u kurar [5](https://developer.android.com/develop/ui/compose/lists).
5. Ek O(N) işler aynı scope'ta: `rows = buildList { … }` (`:288`), `arrivals.publish()` (`:293` + `MessageArrivals.kt:36–45,80–86` → tüm key'ler üzerinde set taraması), `unreadIndex = items.indexOfFirst` (`:298`), `LaunchedEffect(items, …) { bursts.update(items.mapNotNull { … }) }` (`:316` → `MessageBurst.kt:759–880`: `associateBy`, `previous.filter`, `rows.forEach` = 3 ayrı O(N)). Bunlar **Main thread / composition** içinde çalışır. Resmi rehber: "composable fonksiyonlar her frame çalışabilir; gövdede olabildiğince az hesaplama yapın, `remember` ile cache'leyin" [1](https://developer.android.com/develop/ui/compose/performance/bestpractices).

**İç kural ihlali:** R-PERF-8 (pahalı hesaplama composable içinde), R-PERF-12 (bölünmüş/skippable yapı), §12.3 hedefleri. `key`/`contentType` **doğru**; eksik olan bunların `items()` ile tek aralıkta verilmesi.

**Endüstri karşılığı:** Android'in resmi "Follow best practices" belgesi `items(items, key = …)` kullanımını ve "lazy layout'ta `indexOf(item)` yerine `itemsIndexed`" kuralını doğrudan verir; ayrıca "shared Flow'ları ve CompositionLocal okumalarını listenin üstünde bir kez yapın" der [1](https://developer.android.com/develop/ui/compose/performance/bestpractices). Vera'nın gerçek üretim PR'ında "her update bütün mount'lu satırları yeniden çiziyordu (55–66 satır)" sorunu, satır kimliklerini koruyup memoize ederek **update başına < 1 satır** render'a indirilmiş; ölçülmüş [15](https://github.com/bentsignal/vera/pull/255). Aynı proje "ucuz satır" çalışmasında satır mount maliyetini 4,3 ms → 2,9 ms'e, hızlı fling'de yavaş frame sayısını 26 → 0–1'e düşürmüş [16](https://github.com/bentsignal/vera/pull/258).

**Öneri (taslak, uygulanmadı):** Koşullu satırları (typing, "yeni mesaj" çizgisi, load-more footer) da **ViewModel'de önceden hesaplanmış** `ImmutableList<ChatItemUi>`'a dahil et; DSL'i tek `items()` çağrısına indir:

```kotlin
// ChatItemsMapper: DaySeparatorUi / NewMessagesDividerUi / TypingUi de birer ChatItemUi olsun.
LazyColumn(state = listState, reverseLayout = true, contentPadding = contentPadding) {
    items(
        items = items,                              // ImmutableList<ChatItemUi>
        key = { it.key },                          // zaten kararlı (R-PERF-7)
        contentType = { it.contentType() },        // zaten var
    ) { row ->
        // rowAnimation, onBubbleBounds: remember(row.key, …) ile sabit lenmiş lambda'lar
        MessageRow(row, rowParams, callbacks, …)
    }
}
```
`rowAnimation()` ve `onBubbleBounds` lambda'ları `remember(row.key, …)` ile hoist edilmeli; `motionScheme`/`reduceMotion`/`layoutDirection` `MessageList` seviyesinde bir kez okunup `RowStyle` gibi `@Immutable` bir değer olarak satıra geçirilmeli. `arrivals`, `bursts` ve `unreadIndex` bookkeeping'i composition dışına (structural-key'li bir `LaunchedEffect` veya ViewModel) taşınmalı.

**Risk:** "yeni mesaj" çizgisinin indeks davranışı, arrival animasyonlarının yalnızca gerçekten yeni satırda oynaması, `animateItem` ile uyumluluk. `MessageArrivalsTest` / `MessageMotion` review'ları regresyon için kullanılmalı.

**Doğrulama:** Layout Inspector "Highlight recompositions": yeni mesaj gelirken mevcut satırlar **hiç** yanıp sönmemeli; `*-composables.txt` içinde `MessageList` `restartable skippable` olmalı.

---

### F02 — 50 alanlı tek `ChatUiState` ekranın tamamını tek scope yapıyor (P0)

**Konum:** `ChatContract.kt:184–225` (`ChatUiState`: `items`, `peer`, `isPeerOnline`, `peerPresenceStatus`, `isPeerTyping`, `isOffline`, `attachments`, `stickerPacks`, `recentStickers`, `stickerAssets`, `mediaEditor`, `security`, `messageDeletionAnimations`, `isMuted`, …), `ChatScreen.kt:231` (tek collect), `ChatScreen.kt:351` (`ChatScreen(state: ChatUiState, …)`), `ChatViewModel.kt:569–645` (5 kaynaktan tek `combine`).

**Mekanizma.**
- `ChatDestination` state'i okur → her emission'da `ChatDestination` recompose olur → `ChatScreen(state = state)` çağrılır. `ChatUiState` `@Immutable` bir data class olduğu için **eşit** state'ler `StateFlow` tarafından zaten conflate edilir; sorun, *herhangi bir* alan değiştiğinde `ChatScreen`'in ~700 satırlık gövdesinin tamamının yeniden yürütülmesidir.
- Bu gövde `MessageList`'i, `ChatTopBar`'ı, `ChatComposer`'ı, tüm sheet/dialog'ları, `availableMessageKeys`, `selectedMessages`, `unseenMessageCount` gibi O(N) hesapları içerir. Dolayısı **"yazıyor…" göstergesi değiştiğinde** (§12.3'e göre sadece gösterge recompose olmalı) mesaj listesinin DSL'i de yeniden kurulur → F01 tetiklenir.
- `state` combine'ına giren `presenceHeader` (dakika tick'leri), `isPeerTyping`, `screen` (`localState`, `olderMessages.status`, `isOnline`, `stickerLibrary`, `isVisible`, `isPeerBlocked`, `recentReactions`) birbirinden tamamen bağımsız değişim frekanslarına sahip. Resmi "UI state production" rehberi state üretim hattının kaynaklarına göre kapsamlanmasını ister [11](https://developer.android.com/topic/architecture/ui-layer/state-production); Kotlin `combine` ise "herhangi bir upstream emit ettiğinde yeni değer üretir" [12](https://kotlinlang.org/docs/coroutines-flow-operators.html).
- Resmi Android kılavuzu ayrıca şunu not eder: büyük bir modeli alt composable'a `ImmutableList` olarak "unwrap" etmek, modelin `equals`'i ve child'ın `equals`'i olmak üzere **O(N) yapısal eşitliği iki kez** çalıştırır [4](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/references/state-and-stability). `ChatDestination → ChatScreen(state) → MessageList(state.items)` tam olarak bu desendir.

**İç kural ihlali:** R-PERF-12 ("Büyük ekranlar küçük, bağımsız skippable composable'lara bölünür; bir alandaki değişim tüm ekranı recompose etmemeli"), §12.3.

**Endüstri karşılığı:** Üretim chat istemcileri "list-wide state" ile "row state"i ayırır. Cherry Studio'nun ölçülmüş PR'ı: "her streamed update bütün mount'lu satırları yeniden render ediyordu (~94 kez); satırlar mesaj id'sine abone oldu, `extraData` sadece liste-geneli sunum taşıdı → **settled satır 1 kez**, actions context 98 → 2" [17](https://github.com/CherryHQ/cherry-studio-app/pull/1104). Aynı desen Vera PR #102'de "değişmeyen mesaj/satır/tepki/profil nesneleri kimliğini korur; bir güncellemede ~6 satır yeniden çizilir" olarak raporlanmış [18](https://github.com/bentsignal/vera/pull/102).

**Öneri:** State'i **değişim frekansına göre** böl; ekran composable'ını ince bir "shell" yap:

```kotlin
// ViewModel: birbirinden bağımsız StateFlow'lar
val timelineState: StateFlow<ChatTimelineUiState>   // items, canLoadOlder, loadOlderStatus
val headerState:   StateFlow<ChatHeaderUiState>     // peer, online, presence, muted, security
val composerState: StateFlow<ChatComposerUiState>   // attachments, mode, linkPreview, offline
val overlaysState: StateFlow<ChatOverlaysUiState>   // dialogs, sheets, selection, deletion anim.
val typing:        StateFlow<Boolean>              // ayrı, sadece TypingIndicator okur
```
```kotlin
@Composable fun ChatScreen(/* callbacks, holders */) {
    val timeline by viewModel.timelineState.collectAsStateWithLifecycle()
    ChatHeader(headerState = …)          // kendi scope'u
    MessageList(items = timeline.items,  // kendi scope'u; F01 ile birlikte O(V)
                …)
    ChatComposer(state = composer, …)   // kendi scope'u
    ChatOverlays(overlaysState = …)
}
```
Kritik ayrıntı: sık değişen seçim/highlight/typing gibi **satır düzeyi** bilgiler değer olarak değil **lambda provider** olarak geçirilmeli (`isSelected: () -> Boolean`, `isVoting: () -> Boolean`) — resmi skill bunu "lambda providers to leaf composables to isolate recomposition from parent item scopes" olarak tarif eder [3](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/skill). `MessageCallbacks` zaten bu desene kısmen uygundur (`isVotingOnPoll`, `stickerAssetForMessage`, `isScreenVisible`, `MessageCallbacks.kt:39–43`).

**Risk:** MVI sözleşmesi (`ChatAction`/`ChatEffect`) ve `rememberSaveable` state'leri korunmalı; state'ler arası tutarlılık (ör. `messageActions.key` ile `items`) için tek bir "source of truth" kalmalı, sadece *sunum* bölünmeli. Aksi halde "stale form + yeni session" gibi tutarsızlıklar oluşur [11](https://developer.android.com/topic/architecture/ui-layer/state-production).

---

### F03 — `messages` pipeline'ı, timeline değişmese bile tüm satırları yeniden üretiyor (P0)

**Konum:** `ChatViewModel.kt:488–542`.

```kotlin
private val messages: StateFlow<MessagesState> = timeline
    .flatMapLatest { timeline ->
        combine(
            peerReadState, groupSenderNames, groupMentionNames, groupMembers, refreshTicks
        ) { peerState, senderNames, mentionNames, members, _ ->
            val opening = sealedTimeline.openWithFailures(timeline)   // O(N)
            …                                                        // yan etki: hasPendingDecryption.value
            val opened = MessagesState(
                items = buildChatItems(                               // O(N), tüm satırlar
                    timeline = decrypted, peerLastReadAt = …, today = …,
                    senderNames = …, mentionNames = …, groupMembers = …),
                searchableMessages = decrypted.messages.toImmutableList(),
                …
            )
            openingCache.put(conversationId, opened)                  // O(N) kopya + cache yazımı
            opened
        }
    }
    .flowOn(mappingDispatcher)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialMessages)
```

**Mekanizma.** `combine`'e giren 5 akıştan **herhangi biri** emit ettiğinde `buildChatItems` N satırın tamamını sıfırdan üretir. Bunların çoğu "tetikleyici" niteliğinde:

- `peerReadState` (`conversation.map { … }.distinctUntilChanged()`, `:428–432`) — okundu cursor'ı her ilerlediğinde.
- `groupMembers` / `groupSenderNames` / `groupMentionNames` (`:433–459`) — grup üyesi adı, avatarı veya **herhangi bir üyenin read cursor'ı** değiştiğinde (ADR 0046).
- `refreshTicks` (`:478`) — ilk-temas decrypt yeniden denemesinde `+1`.
- `timeline`'ın kendisi (F04 yüzünden sık sık aynı değerle emit eder).

`buildChatItems` (`ChatItemsMapper.kt:67–…`) her mesaj için: `toBodyUi`, tarih/saat formatlama, mention/link çözümleme, `groupReceiptFor`, gruplama (`isSameGroup`), gün ayırıcıları, `HashSet` ile key tekilleştirme yapar. ADR 0002 §7 bunun `Dispatchers.Default`'da yapıldığını söyler — **doğru**, ama "doğru thread'de O(N)" yine O(N)'dur ve sonuç Main'e dönüp tüm ekranı invalidate eder.

`openWithFailures` (`SealedTimelineOpener.kt:87–146`) plaintext sohbette bile `timeline.messages.none { … }` ile O(N) tarar; E2EE sohbette ise `messages.map` + `associateBy` + ikinci `map` ile **3 O(N)** geçiş yapar. ADR 0060 ile E2EE artık varsayılan olduğundan bu yol **her sohbetin ana yolu** hâline gelmiştir. Dahası `withOpenedContent` her şifreli satır için **yeni `Message` instance'ı** üretir → tüm `MessageItemUi` nesneleri yeniden yaratılır (F07).

Ayrıca combine lambda'sı içinde `hasPendingDecryption.value = …` ve `_effects.trySend(...)` gibi **yan etkiler** var; `combine` yeniden çalıştığında bu yazımlar tekrarlanır. Bu, cold flow içinde yan etki barındırma açısından kırılgan bir desendir.

**İç referans:** `docs/reviews/2026-10-25-e2ee-multidisciplinary-review.md:121` bu riski daha E2EE tasarım aşamasında yazmış: *"Re-decrypting on every recomposition → jank and battery drain. Memoize decrypted content per message key."* ve done-criterion olarak *"Decrypted content cached by stable row key; no recomposition-triggered re-decryption"* koymuş. `SealedTimelineOpener` kısmen bunu yapıyor (id → `CachedOpening`), ama **satır modeli** tarafında karşılığı yok.

**Endüstri karşılığı:** Kotlin Flow pratiğinde pahalı türetme öncesinde **küçük yapısal bir key üzerinde `distinctUntilChanged`** uygulanır: *"Project first … Apply distinctUntilChanged to the small structural key … Flatten only after distinctness, and move that work off the UI thread with flowOn"* [12](https://kotlinlang.org/docs/coroutines-flow-operators.html) (operatörün resmi tanımı) ve buna dayalı üretim case study'si [27](https://patrickjackson.dev/case-studies/readthat/kotlin-flows/). Chat tarafında Rongyun ekibinin ölçümlü çalışması tam olarak aynı hatayı tarif eder: *"ViewModel, kullanıcı/grup/üye tablolarındaki her değişiklikte mesaj listesini baştan dolaşıp sayfayı refresh ediyordu"*; çözüm **yalnızca değişen satırı kısmi refresh** etmek olmuş [14](https://segmentfault.com/a/1190000040866332/en).

**Öneri (3 adım):**
1. **Yapısal key:** pahalı bloğa girmeden önce `distinctUntilChanged`:
```kotlin
private data class RenderInputs(
    val timeline: MessageTimeline, val peerLastReadAt: Instant?,
    val senderNames: Map<String,String>, val mentionNames: Map<String,String>,
    val members: List<ConversationParticipant>, val tick: Int,
)
timeline.flatMapLatest { t -> combine(…) { … -> RenderInputs(…) } }
    .distinctUntilChanged { a, b ->
        a.timeline === b.timeline && a.peerLastReadAt == b.peerLastReadAt &&
        a.senderNames == b.senderNames && a.mentionNames == b.mentionNames &&
        a.members == b.members && a.tick == b.tick
    }
    .map { inputs -> renderRows(inputs) }   // buildChatItems + decrypt
    .flowOn(mappingDispatcher)
```
`timeline ===` referans karşılaştırması O(1); `MessageTimeline` bir data class olduğu için `==` O(N) `equals` çalıştırır — bundan kaçınılmalı [4](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/references/state-and-stability).
2. **Satır kimliği cache'i:** `Map<rowKey, CachedRow(message, minimalRenderInputs)>`; yalnızca değişen satırlar için yeni `MessageItemUi` üret, diğerlerinin **aynı instance'ını** koru. Compose'un skip kararı ve `ImmutableList.equals` maliyeti böylece düşer. Ölçülmüş karşılığı: "değişmeyen mesaj ve satırlar render'lar arasında aynı nesne olarak kalır → bir güncellemede ~6 satır" [18](https://github.com/bentsignal/vera/pull/102).
3. **İnce taneli bağımlılık:** `peerLastReadAt` / grup read-cursor bilgilerini satırlara `() -> Boolean` provider olarak ver (F02'deki lambda-provider deseni); tüm listeyi yeniden üretmek yerine yalnızca ilgili teslim/okundu satırları geçersiz kılınır.

**Risk:** `isFirstInGroup`/`isLastInGroup` ve gün ayırıcıları komşu satıra bağlıdır; inkrementel üretimde ekleme/çıkarma kenarındaki 1–2 komşu da yeniden hesaplanmalı. `ChatItemsMapperTest` bu davranışı kapsıyor olmalı.

---

### F04 — `observeMessages` ve `timeline` aynı değeri tekrar tekrar emit ediyor (P0)

**Konum:** `OfflineFirstMessageRepository.kt:264–293`, `:1119–1149`, `ChatViewModel.kt:417–424`.

```kotlin
combine(
    watch(currentStore),
    remote.messageChanges(…).onStart { emit(Unit) },
    currentStore.ballotRefresh,
    network.isOnline,
    e2ee.observeReadiness(conversationId)
) { result, _, _, _, _ -> result }          // ← sonuç birebir aynı olsa da emit
    .mapLatest { result -> … openEncryptedPolls(…) … }
```
`watch(...)`'ın kendi içinde `.distinctUntilChanged()` (`:1125`, `:1148`) vardır; fakat bu **combine'dan önce** olduğu için, 5 tetikleyiciden biri değiştiğinde aynı `result` tekrar aşağı akar. `Kotlin combine`'in tanımı gereği her upstream emission'ı yeni bir downstream değeri üretir [12](https://kotlinlang.org/docs/coroutines-flow-operators.html). `mapLatest` içindeki `openEncryptedPolls` (`messageChanges` yorumunda "her realtime sinyalinde yeniden oku" deniyor) her seferinde `result.data.messages.none { … }` ve iki ayrı `timeline.messages.map` geçişi yapar — yani O(N). `ChatViewModel.timeline` de `flow { collect { emit } }.shareIn(replay = 1)` ile **deduplikasyon olmadan** yayınlar.

Sonuç: **veri değişmemiş olsa bile** `signals()`'ın join emit'i, connectivity değişimi, E2EE readiness veya `ballotRefresh` → F03 → F02 → F01 zincirini çalıştırır. `signals()` ayrıca kanal her join olduğunda da emit eder (`SharedRealtimeChannels.kt:94–110`), yani uygulama ön plana her dönüşte bir "boş" yeniden render dalgası vardır.

**Öneri:**
- `combine(...).distinctUntilChanged()` ekle (en ucuz hâli: referans/identity karşılaştırması, `AppResult.Success` data class'ının O(N) `equals`'inden kaçınmak için özel `areEquivalent`).
- Tetikleyici akışları **UI state üretiminden tamamen ayır**: onlar yalnızca `KeysetPager`'ın refresh motorunu sürmeli. `combine` yerine `watch(store)` tek başına UI'a verilmeli; `messageChanges`/`isOnline`/`readiness` `merge(...).collect { refresh() }` tarzında bir *komut* akışına dönüştürülmeli. Böylece "sinyal = veri geldi" ile "sinyal = yeniden dene" ayrılır.
- `timeline` SharedFlow'a `.distinctUntilChanged()` ve gerekirse `.conflate()` ekle; `Channel.CONFLATED`/`buffer(CONFLATED)` zaten realtime tarafında var, UI tarafında yok.
- `mapLatest` yerine `map` (içerik değişmediyse iptal/yeniden başlatma maliyeti de var) ve yalnızca gerçekten değişen timeline için `openEncryptedPolls`.

**Kanıt:** "Her Flow emission'ını bir UI invalidation sinyali gibi düşünün; ne kadar az gönderirseniz o kadar akıcı olur" [28](https://shakilbd.medium.com/flows-vs-coroutines-in-kotlin-the-complete-practical-guide-053b10d2f368c); resmi operatör dokümanı `distinctUntilChanged`'i "ardışık eşit değerleri atar" olarak tanımlar [12](https://kotlinlang.org/docs/coroutines-flow-operators.html).

---

### F05 — Realtime sinyali başına tam refresh + tam tablo taraması (P1)

**Konum:** `KeysetPager.kt:130–156, 228–232, 234–260`; `OfflineFirstMessageRepository.kt:1090–1117`; `supabase/migrations/20261008200000_messaging.sql:110–130` ve `20261011120000_message_actions.sql:700,810`, `20261120120000_encrypted_polls.sql:71`, `20261128120000_group_polls.sql:94` vb.

**Zincir.** `messages_changed` yalnızca "yeni mesaj" tetikleyicisi değildir; reaction, düzenleme, silme, poll oyu, grup üyelik olayı ve hesap/DSAR migrasyonları da aynı broadcast'i üretir. Her sinyal:

```
signals() → pager.observe().collectLatest { refreshWithRetry { refresh() } }
   refreshLocked():
     fetch(null, 50)                  → get_messages RPC                (ağ #1)
     applyFirstPage(page):
        local.storedKeys()            → SELECT tüm mesaj key'leri        (O(N) DB)
        deleteInChunks(stale)        → DELETE
        local.upsert(page)           → INSERT/UPDATE
        pagingStates.upsert(...)     → write → Room invalidation
     onRefreshed() → syncChanges():
        fetchChanges(since, 200)      → get_message_changes RPC         (ağ #2, en fazla 5 sayfa)
        applyChanges() → storedIds() / upsert / delete → Room invalidation
   → Room Flow yeniden query (N satır) → decoded() → F04 → F03 → F02 → F01
```

`inbox:<uid>` üzerindeki `conversations_changed` aynı anda `OfflineFirstConversationRepository`'yu yeniler → `conversation` StateFlow → `peerReadState`/`groupMembers` → **F03 bir kez daha**. Yani tek bir gelen mesaj, en az iki bağımsız tam yeniden üretim dalgası yaratır.

`collectLatest` sinyal başına önceki refresh'i iptal eder; yoğun sohbette (Vera'nın ölçtüğü senaryo: 83 saniyede 300 mesaj [15](https://github.com/bentsignal/vera/pull/255)) bu, sürekli iptal edilen RPC'ler + tekrarlanan DB yazımları demektir.

**Endüstri karşılığı.** ADR 0002'nin kendi kararı "sinyal sadece refresh komutu, payload içerik taşımaz; en fazla bir ekstra fetch" demiş — bu güvenlik açısından doğru, performans açısından pahalı. Profesyonel çözümler:
- **Coalescing / pacing:** Vera PR #255 "query güncellemeleri ekranlara karede bir, en fazla 400 ms'de bir ulaşır; `markRead` en fazla 2 saniyede bir çıkar; PDS client her update'i bir kez yayınlar (iki kez değil)" [15](https://github.com/bentsignal/vera/pull/255).
- **Delta payload:** Broadcast'e `conversation_id` yerine **değişen mesaj id'leri / değişiklik tipi** eklenip yalnızca o satırların `upsert`'i yapılır; `storedKeys()` tam taraması ve ilk sayfa RPC'si atlanır. Rongyun vakasında "kısmi refresh, sadece değişen oturum/satır" temel düzeltme olmuş [14](https://segmentfault.com/a/1190000040866332/en).
- **Scroll sırasında erteleme:** Rongyun ayrıca "kaydırma durana kadar refresh'i beklet" varyantını değerlendirmiş [14](https://segmentfault.com/a/1190000040866332/en); `StickerBody` zaten `snapshotFlow { listState.isScrollInProgress }` ile benzer bir desen kullanıyor (`StickerBody.kt:62–69`) — aynı fikir veri katmanına taşınabilir.
- **Ayrı tetikleyici/veri kanalları:** sinyal yalnızca "bir şey değişti" der; hangi satırın değiştiğini `get_message_changes` zaten biliyor. İlk sayfayı her seferinde baştan çekmek yerine incremental sync tek başına yeterli olabilir.

**Öneri:** `changes` akışına `debounce(100–250 ms)` / `sample` + `buffer(CONFLATED)` uygula; `refresh()`'i "idempotent delta apply" ile değiştir; broadcast payload'ına en azından `changed_ids` ekle (içerik yine taşınmaz, RLS/RPC güvenlik modeli korunur); `applyFirstPage`'deki `storedKeys()` tam taramasını `paging_state.anchor` ile sınırla. `inbox` sinyalini conversation ve messages pipeline'larından birinde tekilleştir.

**Risk:** Offline-first tutarlılık (ADR 0004'ün gap/anchor mantığı), "sinyal kaybolursa ne olur" (şu an her join refetch garanti veriyor) — coalescing sonrası bu garanti korunmalı. `KeysetPagerTest`, `OfflineFirstMessageRepositoryTest` ve `RealtimeLiveUpdatesRepositoryTest` kapsamı genişletilmeli.

---

### F06 — Sınırsız büyüyen mesaj penceresi: "lazy" listeye rağmen O(N) veri modeli (P1)

**Konum:** `KeysetPager.kt:116` (`limit`), `:160–171` (`window`), `:184–209` (`loadMore`), `:289–300` (`trim`); `OfflineFirstMessageRepository.kt:191–196, 1811–1814`; `MessageDao.kt:16–20, 48–49`.

**Gerçekler.**
- `PAGE_SIZE = 50`, `MAX_STORED = 1_000`. `loadMore()` `limit`'i `+50` artırır ve **`limit` ekran açıkken hiç azalmaz**; `trim()` yalnızca `watchers == 0` olduğunda (sohbetten çıkınca) çalışır (`KeysetPager.kt:151–155, 289–300`).
- `window()` her DB invalidation'ında `observeFirst(shown + 1)` ile **N satırın tamamını** (JSON içerikli `MessageEntity`) okur; `distinctUntilChanged()` bu N entity'nin `equals`'ini (içinde uzun JSON string karşılaştırması) çalıştırır. `decoded()` yine N satırı map'ler (`:1154–1170`).
- `ChatUiState.items` N adet `ChatItemUi` tutar; `searchableMessages` **ikinci bir tam kopya** (`ChatViewModel.kt:528`); `ChatOpeningCache` en fazla 4 sohbet için bunların ikisini birden saklar (`ChatOpeningCache.kt:70–80`).
- `LazyColumn` yalnızca V satırı *compose* eder; fakat F01 yüzünden **N item descriptor'ı** üretir. Yani "lazy" olmasına rağmen composition maliyeti N ile büyür.

**Endüstri karşılığı.** Android resmi dokümanı büyük veri kümeleri için **Paging 3 + `collectAsLazyPagingItems()`** ve `itemKey`/`itemContentType` kullanımını önerir [6](https://developer.android.com/develop/ui/compose/quick-guides/content/lazily-load-list) [5](https://developer.android.com/develop/ui/compose/lists) [23](https://developer.android.com/jetpack/androidx/releases/paging). Paging 3'ün `PagingConfig.maxSize`, `prefetchDistance`, `enablePlaceholders`, arka planda `DiffUtil` hesaplaması ve "aynı anda birden fazla istek yok" garantileri tam bu sınıfın çözümüdür [13](https://android-developers.googleblog.com/2020/07/getting-on-same-page-with-paging-3.html). WhatsApp benzeri istemciler mesaj geçmişini 20–50'lik sayfalarla, Room + `Flow`/`DiffUtil` ile **pencereli** tutar [29](https://medium.com/@asankitkumar8130/building-whatsapp-style-chat-pagination-with-application-level-caching-in-kotlin-multiplatform-9248dd6a1620). Web tarafında da aynı problem "windowing / virtualization" ile çözülür: OpenHands'in issue'unda hedef "1.000+ satırlık sohbette mount'lu satır sayısı < 50 ve sabit kalmalı" [30](https://github.com/OpenHands/OpenHands/issues/17817); Vera PR #255 "live window yeni mesajları sayfa sayfa takip eder, uzun pencere sohbet kapanınca bırakılır" [15](https://github.com/bentsignal/vera/pull/255).

**KMP'ye özel not:** Bu repo Compose Multiplatform kullandığı için AndroidX Paging'in eski "Android-only" kısıtı artık geçerli değil: AndroidX Paging 3.3+ `paging-common`/`paging-compose` artifact'leri KMP target'ları yayınlıyor; Cash App'in `multiplatform-paging`'i de `app.cash.paging` ad alanıyla aynı API'yi iOS/JVM/Desktop'a taşır [31](https://github.com/cashapp/multiplatform-paging) [32](https://medium.com/@kmpbits/fuel-strategy-paging-in-compose-multiplatform-kmp-bits-c238a239219d). Mevcut `Room3` + bundled SQLite driver (`ADR 0004 §2`) üzerine bir `PagingSource<TimeKey, Message>` yazmak mimari olarak uyumlu görünüyor; **ancak** sürüm/ABI uyumu gerçek build olmadan doğrulanamaz (§9).

**Öneri (kademeli):**
1. Kısa vadeli: `limit` için **üst sınır + kaydırmalı pencere** (ör. max 300 satır; kullanıcı yukarı kaydırdıkça eski satırlar düşer, aşağı döndükçe geri yüklenir), `searchableMessages` kopyasını kaldır (arama doğrudan DB'ye/ayrı use case'e gitsin), `ChatOpeningCache`'e yalnızca ilk sayfayı/özeti koy.
2. Orta vadeli: `KeysetPager`'ı `PagingSource`/`Pager` modeline taşı veya en azından `observeFirst`'i `LIMIT/OFFSET` yerine **cursor-key'li sabit pencere** ile değiştir; `Flow<PagedList<T>>` yerine `Flow<PagingData<…>>` + `items(count, key, contentType)`. Day separator'ları `PagingData.insertSeparators()` ile üret (resmi Paging 3 deseni [13](https://android-developers.googleblog.com/2020/07/getting-on-same-page-with-paging-3.html)).
3. `PagedList`/`MessageEntity` üzerindeki O(N) `equals`'i kaldır: karşılaştırma için `(size, firstKey, lastKey, version)` gibi **O(1) yapısal key** kullan. Resmi uyarı: büyük koleksiyonları besleyen lazy layout modellerinde `@Immutable`/`ImmutableList`'in yapısal eşitliği O(N)'ye yol açar [4](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/references/state-and-stability).

**Risk:** `reverseLayout` + keyset cursor + scroll anchoring (ADR 0004'ün `anchor`/gap mantığı), arama sonucuna "jump" (`ChatScreen.kt:418–443`), medya galerisi ve widget'ların aynı DB'yi kullanması.

---

### F07 — E2EE varsayılan olduğu için her emission'da tüm satır kimlikleri değişiyor (P1)

**Konum:** `SealedTimelineOpener.kt:87–146`, `ChatItemsMapper.kt:67–190`, `ADR 0060`.

**Mekanizma.** `openWithFailures` cache hit olsa bile `message.withOpenedContent(remembered.content)` ile **yeni bir `Message`** döndürür (`:104–129`); ardından `associateBy` + ikinci `map` ile quote'lar güncellenir (`:135–145`). `buildChatItems` bu yeni `Message` listesinden **her satır için yeni `MessageItemUi`/`MessageBodyUi`** üretir. Sonuç: `ImmutableList<ChatItemUi>` tamamen yeni referanslardan oluşur. Compose `@Immutable` + strong skipping altında `equals` ile skip edebilir, ama (a) `equals` N satır × derin alan karşılaştırmasıdır, (b) F01'in yeni lambda'ları zaten skip'i engeller, (c) `ChatUiState.equals` aynı listeyi bir kez daha karşılaştırır [4](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/references/state-and-stability).

ADR 0060 (2026-11-05) ile E2EE artık "her günkü sohbet" olduğundan bu maliyet **opt-in değil, varsayılandır**; eskiden yalnızca şifreli sohbetlerde görülen jank şimdi tüm sohbetlerde görülür.

**Öneri:** F03/2'deki satır kimliği cache'i doğrudan bunu çözer: `(messageId, ciphertext, keyState, editedAt, reactionsVersion, readCursor)` tuple'ı değişmediyse **aynı `MessageItemUi` instance'ını** geri ver. `SealedTimelineOpener` plaintext'i zaten id bazlı cache'liyor (`opened` map'i); aynı disiplin UI modeline de uygulanmalı. İç denetim raporunun önerdiği gibi: *"Decrypted content cached by stable row key; no recomposition-triggered re-decryption"* (`docs/reviews/2026-10-25-e2ee-multidisciplinary-review.md:133`).

**Endüstri:** "değişmeyen mesaj/satır/tepki/profil nesneleri render'lar arasında aynı kimliği korur" [18](https://github.com/bentsignal/vera/pull/102); Cherry Studio'da satır başına id aboneliği ile 94 → 1 render [17](https://github.com/CherryHQ/cherry-studio-app/pull/1104).

---

### F08 — Satır başına ağır composition ve her layout'ta `boundsInRoot()` (P1)

**Konum:** `MessageBubble.kt:178–460`, `:580–810`; `MessageList.kt:157–200`; `MessageGestures.kt:62–185`; `MessageBurst.kt:745–757`.

**Satırın ilk composition maliyeti (her görünür satır için):**
- `rowAnimation()`: `Modifier.animateItem(...)` + (arrival ise) `graphicsLayer { }`, 2 `Animatable`, 2 `LaunchedEffect`, `MaterialTheme.motionScheme`, `LocalLayoutDirection`, `rememberMetoReduceMotion()` (`MessageList.kt:157–200`).
- `MessageBubble`: `animateColorAsState` (highlight), `Animatable` (jump pulse) + `LaunchedEffect(keyframes)`, `rememberMetoHaptics`, `rememberCoroutineScope`, `rememberLinkAccessibilityActions` + `semantics { customActions = buildList { … } }`, `SwipeToReply` (`pointerInput` + `Animatable` + `graphicsLayer`), `Surface(onClick = …)` + `longPressAnywhere` (`pointerInput`), **3 ayrı `AnimatedVisibility`** (reactions / seen-by / failed), `MetoDropdownMenu` (`:209–460`).
- `BubbleBody`: `rememberTransition(MutableTransitionState(message.body))` + `AnimatedVisibility` (`:600–640`).
- `onGloballyPositioned { coordinates -> val bounds = coordinates.boundsInRoot(); onBubbleBounds(IntRect(...)) }` (`:330–343`): **her balonun** her layout pass'inde kök koordinatları hesaplanır ve `MessageBursts.track()` çağrılır (`MessageBurst.kt:745`: `LinkedHashMap.remove` + `put` + `trimTrackedBubbles`). Bu iş, silme animasyonu **hiç beklenmiyorken** bile yapılır. Kaydırma sırasında her görünür balonun koordinatı her frame değişir → her frame V adet `boundsInRoot()` + map yazımı.

Resmi Android performans becerisi bu konuda nettir: *"Never track onGloballyPositioned coordinates in MutableState to position floating content"*, *"Wrap frequently changing state reads in lambdas … defer to Layout/Draw"*, *"Propagate CompositionLocals in Lazy Items … resolve once in the parent"* [3](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/skill) [4](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/references/state-and-stability). Ayrıca resmi codelab: *"Scroll sırasında oluşan recomposition neredeyse her zaman gereksizdir ve kaçınılmalıdır"* [9](https://developer.android.com/codelabs/jetpack-compose-performance).

**Endüstri karşılığı.** Rongyun IM vakası `onBindViewHolder` içinde avatar üretimi (MD5 + Bitmap + IO) ve tarih formatlamayı bularak hepsini **veri kaynağına önceden hesaplanmış string/asset** olarak taşımış; ayrıca 5 katmanlı item layout'unu 2 katmana indirmiş [14](https://segmentfault.com/a/1190000040866332/en). Vera PR #258 "row başına Reanimated nesneleri her satırda kuruluyordu; hareketsiz satırların animated style'ı boş bırakıldı → 4,3 ms → 2,9 ms / satır, 26 yavaş frame → 0" [16](https://github.com/bentsignal/vera/pull/258). MetoChat'te tarih/saat formatlama zaten doğru yerde (mapper); eksik olan **animasyon/state nesnelerinin koşullu kurulumu** ve **koordinat takibinin gating'i**.

**Öneri:**
1. `onBubbleBounds` yalnızca `messageDeletionAnimations.isNotEmpty()` (veya o key için bekleyen burst) olduğunda bağlanmalı; aksi hâlde modifier zincirinde `onGloballyPositioned` hiç olmamalı. Alternatif: `MessageBursts` içinde `track` çağrısını `LaunchedEffect`'e/tek bir koordinat toplayıcıya taşı.
2. `animateItem` ve arrival `graphicsLayer` yalnızca gerçekten animasyon gerektiren satıra uygulanmalı; `rowAnimation()`'ın `motionScheme`/`reduceMotion`/`layoutDirection` okumaları `MessageList` seviyesine hoist edilmeli.
3. 3 `AnimatedVisibility` + `rememberTransition`, ilgili veri yoksa (reactions boş, seen-by null, failed false) **hiç** kurulmamalı; basit `if` ile değiştirilmeli. Bu, animasyon özelliğini kaldırmaz — yalnızca "durum yoksa animasyon nesnesi de yok" der (Vera'nın yaptığı gibi [16](https://github.com/bentsignal/vera/pull/258)).
4. `semantics { customActions = buildList { … } }` her recomposition'da yeni liste üretir; `remember(message.messageId, isActive, …)` ile cache'lenmeli.
5. `MessageBubble`'a `listState: LazyListState` verilmesi yalnızca sticker satırı için gereklidir (`StickerBody.kt:62`); tüm balonlara geçirmek yerine yalnızca `MessageBodyUi.Sticker` dalına indirgenebilir. `StickerBody`'de `listState.isScrollInProgress` composition'da okunuyor → scroll başlangıç/bitişinde tüm sticker satırları recompose olur; bunun yerine `snapshotFlow`/`derivedStateOf` ile effect içinde okunmalı (kod yorumu bunu zaten "sadece gesture start/end" diye savunuyor, ama yine de V satırlık bir invalidation'dır).

**Not:** Bu maddelerin hiçbiri **Liquid Glass** ile ilgili değildir; cam dolguları `core:designsystem` içinde kalır, burada söz konusu olan balonun kendi modifier/animasyon/state maliyetidir.

---

### F09 — `Set<String>` parametresi ve O(N) arama/sayım işleri (P2)

**Konum:** `MessageList.kt:267` (`selectedMessageKeys: Set<String>`), `ChatScreen.kt:397–407`, `:774`, `MessageList.kt:298`, `ChatScreen.kt:424–439`, `MessageCallbacks.kt:37`, `ChatItemsMapper.kt:44–52`.

**Gerçekler.**
- `MessageList` imzasında `Set<String>` var: **R-PERF-3'ün doğrudan ihlali** ("List, Map, Set composable parametresi olarak verilmez"). Strong skipping altında unstable parametreler `===` ile karşılaştırılır; `selectedMessageKeys` `remember(selectedMessageKeysState.value, availableMessageKeys) { …intersect(…) }` ile üretildiği için **`state.items` her değiştiğinde yeni bir `Set` instance'ı** oluşur (boş olsa bile). Yani her yeni mesajda bu parametre değişir → `MessageList` kesin recompose olur.
- `unseenMessageCount(state.items, …)` (`MessageArrivals.kt:101–106`) `indexOfFirst` + `subList().count{}` ile O(N) — üstelik `ChatScreen`'in **her** recomposition'ında (sadece items değişince değil) çalışır.
- `unreadIndex` (`MessageList.kt:298`) O(N) `indexOfFirst`.
- Arama sonucuna jump (`ChatScreen.kt:424`), quote'a tıklama (`ChatScreen.kt:~470`), `availableMessageKeys`, `selectedMessages` — hepsi O(N) tarama. Resmi doküman "items bloğu içinde `indexOf(item)` O(N²)'ye yol açar; `itemsIndexed` kullanın" der [1](https://developer.android.com/develop/ui/compose/performance/bestpractices).
- `MessageTimeline.outgoingItemKey()` (`ChatItemsMapper.kt:44–52`) her outgoing mesaj için `messages.any { … }` ile O(N) tarama yapar (outgoing sayısı küçük olduğu için düşük etkili).

**Öneri:** `ImmutableSet<String>` (veya `selectedKeys: () -> Boolean` provider); ViewModel/mapper'da `Map<rowKey, index>` üret (O(N) bir kez, arka planda) ve jump/quote/unread anchor işlerini O(1) yap; `unseenMessageCount`ı `derivedStateOf` + önceden hesaplanmış anchor index'i ile O(1)'e indir; `selectedMessageKeys` boşken **`emptySet()` singleton** döndür ki referans değişmesin. `onVotePoll(optionIds: List<String>)` gibi callback tiplerini de `ImmutableList`'e çevir (R-PERF-3).

---

### F10 — Progress akışları tüm timeline'ı invalidate ediyor (P2, medya gönderirken P1)

**Konum:** `OfflineFirstMessageRepository.kt:1355–1359`, `:1313`, `:1785–1786`; `ChatViewModel.kt:2497–2502`; `MediaDownloads.kt:111–119`; `AudioPlayback.kt:219–255`; `ImageAlbum.kt:341–345`; `StickerBody.kt:62–80`.

| Kaynak | Frekans | Yol | Etki |
| --- | --- | --- | --- |
| Upload progress | %1 adım → **≈100 emit / dosya** | `store.updateOutgoing` → `watch` combine → F04 → F03 → F02 → F01 | Fotoğraf gönderirken tüm liste ~100 kez yeniden kurulur |
| Hazırlık (prepare) progress | onlarca emit | aynı | aynı |
| `MediaDownloads.publish(stored)` | Room `observeStoredMedia()` her emission'ında | `states` map'inin **tamamı** yeniden yazılır (`:111–119`) | görünen tüm medya satırları invalidate olur |
| `AudioPlayback.track()` | `delay(16 ms)` ~60 fps | `progress`/`positionMillis` snapshot state | Yalnızca aktif satır okuyor (`VoiceMessage.kt:123,259–272`) — **doğru**, ama 60 fps'lik bir satır recomposition'ı + `MediaFormatter.duration` string üretimi var |
| `ImageAlbum` auto-download | görünür her tile | `LaunchedEffect(needsFetch) { onDownload(true) }` | Hızlı scroll'da onlarca eşzamanlı istek; `Semaphore(…)` sınırlıyor ama yine de iş |
| Sticker scroll state | gesture start/end | `listState.isScrollInProgress` composition'da | tüm sticker satırları |

**Endüstri:** Vera PR #255 "query güncellemeleri karede bir / 400 ms'de bir", `markRead` 2 s'de bir [15](https://github.com/bentsignal/vera/pull/255); `MediaDownloads.progress` zaten "ring'i hareket ettirmeyen tick'i at" kuantalaması yapıyor (`MediaDownloads.kt:86–93`) — yani **doğru desen projede mevcut**, sadece upload tarafına uygulanmamış.

**Öneri:** Upload/prepare progress'i timeline listesinden **ayırr**: `ConversationStore.progress = MutableStateFlow<Map<ClientMessageId, Float>>` (veya `mutableStateMapOf`) ve yalnızca ilgili bubble bu entry'yi okusun; `outgoing` StateFlow'u yalnızca *durum geçişlerinde* (Sending→Uploading→Sending→Failed) güncellensin, yüzde değişimlerinde değil. `MediaDownloads.publish` yalnızca farklılık varsa yazsın (`if (states[path] != newValue)`), `AudioPlayback` progress'ini `graphicsLayer`/`drawBehind` fazına taşısın (R-PERF-5), auto-download `isScrollInProgress == false` ile gate'lensin (sticker'da olduğu gibi).

---

### F11 — Composition içinde O(N) bookkeeping ve açılış cache'inde iki tam kopya (P2)

**Konum:** `MessageList.kt:288–330, :341` (`onPlaced { arrivals.retire() }`); `MessageArrivals.kt:36–66`; `MessageBurst.kt:759–880`; `ChatViewModel.kt:528–532`; `ChatOpeningCache.kt:70–80`.

- `arrivals.publish(rows, …)` **composition sırasında** çalışır ve `MessageArrivals.retire()` (`onPlaced`) `published` listesinin tamamını `LinkedHashSet`'e yeniden yazar (O(N)). `onPlaced`'in layout pass'lerinde tekrar tekrar çağrılıp çağrılmadığı **cihaz trace'i olmadan kesin söylenemez**; risk olarak işaretlenmeli ve System Trace ile doğrulanmalı (§9). Kod yorumu "per-frame bookkeeping, recomposition schedule etmez" diyor — snapshot state yazmadığı için doğru, ama CPU maliyeti yine Main thread'dedir.
- `LaunchedEffect(items, messageDeletionAnimations)` içindeki `bursts.update(items.mapNotNull { … })` O(N) map + `associateBy` + `previous.filter` + `rows.forEach` — `LaunchedEffect` composition context'inde (Main) çalışır.
- `MessagesState` iki tam kopya tutar: `items` (N UI satırı) ve `searchableMessages` (N domain mesajı). `openingCache.put()` **her** `messages` emission'ında yeni bir `CacheState` + yeni `LinkedHashMap` allocate eder ve bu iki kopyayı 4 sohbete kadar bellekte tutar. Bu, uzun sohbet + çok sohbet gezintisinde GC baskısı ve bellek artışı demektir; GC pause'ları da jank olarak görünür [21](https://daily.dev/posts/why-your-lazycolumn-is-still-janky-bg3pqalie).

**Öneri:** `publish`/`update` yalnızca **yapısal değişiklikte** (key listesi hash'i / `items` referansı değişince) çağrılsın; `bursts` için yalnızca görünür pencere + bekleyen silme key'leri izlensin; `arrivals` bounded cache'i (512) zaten var, `retire()` incremental yapılsın. `searchableMessages` kaldırılıp arama ayrı bir use case/DB query'ye taşınsın; `ChatOpeningCache` yalnızca ilk sayfayı/özeti saklasın ve `put` yalnızca timeline gerçekten değiştiğinde çalışsın (F03/1 ile birlikte bedava gelir).

---

### F12 — Release derlemesi ve ölçüm altyapısı performansı "görünür" kılıyor (P2)

**Konum:** `androidApp/build.gradle.kts:50–58` (`isMinifyEnabled = false`), `settings.gradle.kts` (`:benchmark` / `:baselineprofile` modülü **yok**), `build-logic/.../KmpComposeConventionPlugin.kt:34–37` (Compose raporları yalnızca `-Pmetochat.composeReports=true` ile), `PROJECT_RULES.md:963–970` ("R8 (`isMinifyEnabled = true`) release'de açık", "Macrobenchmark (`:benchmark`)", "Baseline Profiles (`:baselineprofile`)"), `.github/` dizini yok.

**Gerçekler / çelişki.** Proje kuralı R8'in release'de açık olduğunu ve benchmark/baseline profile modüllerinin var olduğunu iddia eder; kodda **ikisi de yoktur**. `compose-stability.conf` doğru uygulanmış (R-PERF-2), ancak R-PERF-4'ün "tüm UI modelleri stable / screen composable'ları restartable skippable" doğrulaması CI'da yapılmıyor; raporlar opt-in. Bu depoda daha önce yapılan profesyonel denetim de aynı iki boşluğu bağımsız olarak saptamıştır: `F04 · Standartlarda yazılı ama çalışmayan CI/yayın kapısı (P1)` ve `F12 · Android release R8 kapalı` (`MetoChat_Profesyonel_Denetim_2026-10-30.md:39,47`). Yani bu bulgu yeni bir keşif değil, **performans açısından henüz kapatılmamış** bir borçtur.

**Endüstri.** Resmi Baseline Profiles dokümanı: *"release build'inizde `isMinifyEnabled = true` olmalı; R8 profil kurallarını obfuscate edilmiş koda yeniden yazar"* ve *"Baseline Profiles ilk açılıştan itibaren kod yürütme hızını ~%30 artırır"* [7](https://developer.android.com/topic/performance/baselineprofiles/overview). Compose performans rehberi: *"Doğru performans sonucu için release modunda, gerçek cihazda ölçün; debug modu önemli bir performans cezası getirir ve baseline profile kullanmaz"* [8](https://developer.android.com/training/wearables/compose/performance) [3](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/skill). Google'ın performans yol haritası da ilk adım olarak R8 + Baseline Profile + Macrobenchmark'ı sıralar [25](https://developer.android.com/blog/posts/leveling-guide-for-your-performance-journey). Debug build'lerin Compose için "anlamsız derecede yavaş" olduğu toplulukta da yaygın bir gözlemdir [33](https://stackoverflow.com/questions/70592694/laggy-lazy-column-android-compose).

**Öneri:** (1) release'de R8'i aç ve ProGuard/kural dosyalarını KMP + Haze + Coil + Supabase için doğrula; (2) `:baselineprofile` + `:benchmark` modülleri ekle, kritik yol olarak "sohbet açılışı + 100 satır fling + yeni mesaj gelişi + fotoğraf upload'ı" senaryolarını tanımla; (3) CI'da `-Pmetochat.composeReports=true` ile `*-classes.txt`/`*-composables.txt` çıktısını parse edip R-PERF-4'ü kapı yap; (4) JankStats / Macrobenchmark `FrameTimingMetric` eşiklerini §12.3'e bağla. **Bu madde tek başına kök nedeni düzeltmez**, ama diğer tüm düzeltmelerin etkisini ölçülebilir kılar ve ilk kurulum sonrası jank'ı azaltır.

**Not:** R8 açmak, E2EE/Kotlinx Serialization/Haze shader'ları için keep kuralları gerektirir; körü körüne açılmamalı (mevcut `proguard-rules.pro` gözden geçirilmeli).

---

### F13 — Düşük frekanslı ama tam ekran tetikleyen akışlar (P3)

`presenceStatusFlow` çevrimdışı kişide dakika sınırlarında emit eder (`PresenceStatusLabel.kt:78–…`); `observeOnlineUserIds()` global presence kanalından beslenir (`SupabasePresenceRepository.kt:184–199`); `isPeerTyping`, `isOnline`, `screen.isScreenVisible` hep aynı `state` combine'ındadır. Sonuç: dakikada bir, hiçbir mesaj değişmemişken tüm ekran yeniden compose olur. F02 (state bölünmesi) bunu da çözer. `markAsReadWhileVisible` (`ChatViewModel.kt:2595–2613`) 300 ms debounce'ludur — doğru; ancak `conversation.unreadCount` değişimi yine `peerReadState` üzerinden F03'ü tetikler.

---

## 5. Profesyonel chat uygulamaları bu sorunları nasıl çözüyor?

| Yaklaşım | Kim / kaynak | MetoChat'teki karşılığı |
| --- | --- | --- |
| **Native `RecyclerView` + view-type havuzu + `DiffUtil`/`ListAdapter`** ( WhatsApp ve Google Messages için tarif edilen model; DiffUI arka planda hesaplanır, yalnızca değişen item bind edilir) | [24](https://learn.teamzlab.com/lessons/android-interview-mastery/54-recyclerview-vs-lazycolumn-legacy-vs-modern-ui-tradeoffs.html) [34](https://thelinuxcode.com/recyclerview-in-android-2026-a-practical-performancefirst-guide-with-a-complete-example/) | Compose'ta bunun karşılığı `items(key, contentType)` + **satır kimliğini korumak**. MetoChat key/contentType'i var, kimliği yok (F01/F07). |
| **Paging / cursor-based windowing**, sınırlı bellek penceresi | Android Paging 3 [13](https://android-developers.googleblog.com/2020/07/getting-on-same-page-with-paging-3.html) [6](https://developer.android.com/develop/ui/compose/quick-guides/content/lazily-load-list); WhatsApp-benzeri KMP örneği [29](https://medium.com/@asankitkumar8130/building-whatsapp-style-chat-pagination-with-application-level-caching-in-kotlin-multiplatform-9248dd6a1620); web tarafı virtualization hedefi [30](https://github.com/OpenHands/OpenHands/issues/17817) | `KeysetPager` keyset cursor kullanıyor (**doğru**) ama pencereyi büyütüp hiç küçültmüyor (F06). |
| **Kısmi refresh: yalnızca değişen satır** | Rongyun IM optimizasyon vakası: "her tablo değişiminde tüm listeyi dolaşıp refresh" → kısmi refresh; ayrıca `onBindViewHolder` içindeki formatlama/avatar üretimi veri kaynağına taşındı, item layout 5 → 2 katman [14](https://segmentfault.com/a/1190000040866332/en) | F03/F05/F08 ile birebir aynı hata. `buildChatItems` formatlamayı doğru yerde yapıyor ama **her seferinde hepsini** yapıyor. |
| **Satır kimliği / memoization / id bazlı abonelik** | Vera #102 [18](https://github.com/bentsignal/vera/pull/102) ve #255 [15](https://github.com/bentsignal/vera/pull/255): 55–66 → < 1 satır/update, 824 → ~10; Cherry Studio #1104 [17](https://github.com/CherryHQ/cherry-studio-app/pull/1104): ~94 → 1 render, extraData 97 → 0 | F02/F07: `ChatUiState` tek nesne; satırlar id bazlı abone değil. |
| **Ucuz satır: animasyon/state nesnelerini koşullu kur** | Vera #258 [16](https://github.com/bentsignal/vera/pull/258): 4,3 → 2,9 ms/satır, 26 → 0 yavaş frame; Rongyun ViewHolder preload havuzu [14](https://segmentfault.com/a/1190000040866332/en) | F08: her balonda 3 `AnimatedVisibility` + transition + `animateItem` + her layout'ta koordinat. |
| **Sinyal coalescing / pacing / throttle** | Vera #255: "query güncellemeleri karede bir, ≤400 ms; markRead ≤2 s; her update bir kez yayınlanır" [15](https://github.com/bentsignal/vera/pull/255) | F04/F05/F10: sinyal → tam refresh, progress → tam timeline. |
| **Arrival'ları batch'le, scroll anchor'ı koru** | Vera #258 [16](https://github.com/bentsignal/vera/pull/258) ve #275 [35](https://github.com/bentsignal/vera/pull/275) | `MessageArrivals` / `AutoScrollToNewest` zaten bunun farkında (`MessageList.kt:501–536`); korunmalı, F01 dönüşümünde bozulmamalı. |
| **Ölçüm: release + R8 + Baseline Profile + Macrobenchmark** | [7](https://developer.android.com/topic/performance/baselineprofiles/overview) [8](https://developer.android.com/training/wearables/compose/performance) [25](https://developer.android.com/blog/posts/leveling-guide-for-your-performance-journey) | F12: release'de R8 kapalı, ölçüm modülü yok. |

### 5.1 Çıkarılacak tasarım ilkesi

Profesyonel istemcilerde ayırt edici olan şey "hangi widget kullanıldığı" değil, **"bir olayın kaç satırı geçersiz kıldığı"**dır. Ölçülmüş örneklerde hedef hep aynı: *bir güncelleme → yalnızca değişen satır(lar), en fazla bir avuç; geri kalan satırların nesne kimliği korunur* [15](https://github.com/bentsignal/vera/pull/255) [17](https://github.com/CherryHQ/cherry-studio-app/pull/1104) [18](https://github.com/bentsignal/vera/pull/102). MetoChat bugün bunun tersini yapıyor: *bir güncelleme → N satır*.

---

## 6. Best-practice kontrol matrisi

| # | İlke (kaynak) | MetoChat | Bulgu |
| --- | --- | --- | --- |
| 1 | `items(items, key, contentType)` — tek interval, kararlı primitive key, heterojen listede contentType [1](https://developer.android.com/develop/ui/compose/performance/bestpractices) [5](https://developer.android.com/develop/ui/compose/lists) | ⚠️ key/contentType var, `items()` yok | F01 |
| 2 | Pahalı hesaplamayı composable dışına, `remember`/ViewModel'e [1](https://developer.android.com/develop/ui/compose/performance/bestpractices) | ❌ `MessageList` içinde 4 ayrı O(N) | F01, F09, F11 |
| 3 | Sık değişen state'i lambda modifier ile Layout/Draw'a ertele [10](https://developer.android.com/develop/ui/compose/performance/phases) [1](https://developer.android.com/develop/ui/compose/performance/bestpractices) | ✅ kısmen (`graphicsLayer`, `drawBehind`, `derivedStateOf`) / ❌ `isScrollInProgress`, `onGloballyPositioned` | F08, F10 |
| 4 | `CompositionLocal` okumalarını lazy item içinde değil parent'ta bir kez yap [3](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/skill) | ❌ `rowAnimation()` her satırda 3–4 local okuyor | F01 |
| 5 | Büyük ekranda state'i böl, bağımsız skippable scope'lar [11](https://developer.android.com/topic/architecture/ui-layer/state-production) [3](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/skill) | ❌ 50 alan / tek collect | F02 |
| 6 | `List/Map/Set` parametre yerine immutable koleksiyon / lambda provider (iç kural R-PERF-3) | ❌ `Set<String>` | F09 |
| 7 | Pahalı türetmeden **önce** küçük yapısal key ile `distinctUntilChanged` [12](https://kotlinlang.org/docs/coroutines-flow-operators.html) [27](https://patrickjackson.dev/case-studies/readthat/kotlin-flows/) | ❌ dedup yanlış yerde / yok | F03, F04 |
| 8 | Flow emission'ı = UI invalidation; conflate/debounce/sample [28](https://shakilbd.medium.com/flows-vs-coroutines-in-kotlin-the-complete-practical-guide-053b10d2f368c) [12](https://kotlinlang.org/docs/coroutines-flow-operators.html) | ⚠️ realtime tarafında var, veri/UI tarafında yok | F04, F05, F10 |
| 9 | `flowOn` upstream içindir; collector yine caller dispatcher'ında çalışır [12](https://kotlinlang.org/docs/coroutines-flow-operators.html) | ⚠️ `messages` Default'da, `state` combine'ı Main'de | F03 |
| 10 | Büyük veri kümesinde Paging 3 / sınırlı pencere [6](https://developer.android.com/develop/ui/compose/quick-guides/content/lazily-load-list) [13](https://android-developers.googleblog.com/2020/07/getting-on-same-page-with-paging-3.html); KMP için [31](https://github.com/cashapp/multiplatform-paging) [32](https://medium.com/@kmpbits/fuel-strategy-paging-in-compose-multiplatform-kmp-bits-c238a239219d) | ⚠️ keyset var, pencere sınırsız | F06 |
| 11 | Büyük koleksiyonu besleyen lazy modellerde O(N) yapısal `equals`'ten kaçın [4](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/references/state-and-stability) | ❌ `PagedList`/`MessageTimeline`/`ChatUiState` O(N) equals | F03, F06, F07 |
| 12 | Debug build ile performans yargısı vermeyin; R8 + Baseline Profile + Macrobenchmark [8](https://developer.android.com/training/wearables/compose/performance) [7](https://developer.android.com/topic/performance/baselineprofiles/overview) | ❌ release R8 kapalı, modül yok | F12 |
| 13 | Recomposition sayısına değil, **composable maliyetine** ve ölçüme odaklanın [3](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/skill) [4](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/references/state-and-stability) | ⚠️ iç kurallar sayı hedefi koymuş; ikisi birlikte gerekli | §9 |

---

## 7. Hedef mimari (önerilen, uygulanmadı)

```
                    ┌──────────────────────────────┐
                    │ Realtime sinyalleri (conflate)│
                    │  coalesce 100–250 ms          │
                    └──────────────┬───────────────┘
                                   │ sadece KOMUT (veri değil)
                                   ▼
┌────────────────────────────────────────────────────────────────────┐
│ core:data  ─ Delta sync: değişen id'ler → tek transaction upsert      │
│             ─ PagingSource / sabit boyutlu keyset penceresi (≤ 300)   │
│             ─ Room Flow: yalnızca pencere + O(1) yapısal version key   │
└──────────────────────────────┬─────────────────────────────────────┘
                               │ Flow<WindowChange>  (O(1)/O(değişen))
                               ▼
┌────────────────────────────────────────────────────────────────────┐
│ ChatViewModel                                                       │
│  ─ distinctUntilChanged(structural key) → SADECE değişen satırları    │
│    yeniden üret; row cache aynı instance'ı korur                      │
│  ─ decrypt pass yalnızca yeni/değişen ciphertext için                  │
│  ─ 4 ayrı StateFlow: timeline / header / composer / overlays          │
│  ─ progress, typing, presence: ayrı ince taneli state holder'lar       │
└──────────────────────────────┬─────────────────────────────────────┘
                               ▼
┌────────────────────────────────────────────────────────────────────┐
│ ChatScreen (ince shell)                                             │
│   ChatHeader(headerState)   MessageList(timelineState)                │
│   ChatComposer(…)           ChatOverlays(…)                            │
│      └─ LazyColumn { items(items, key, contentType) { … } }  ← O(V)   │
│      └─ satır: koşullu animasyon, gated bounds, hoist edilmiş still   │
└────────────────────────────────────────────────────────────────────┘
                               ▼
        (DEĞİŞMEDİ) core:designsystem Liquid Glass / Haze katmanı
```

**Korunacak davranışlar:** `reverseLayout`, `key = "senderId:clientId"` (optimistic → stored geçişinde aynı kalır, ADR 0002 §7), `contentType` havuzları, `MessageArrivals` (scroll sırasında arrival replay'i önler), `AutoScrollToNewest`, `LoadMoreNearEnd`, E2EE "fail-closed" davranışı, offline-first/outbox garantileri, glass görselleri.

---

## 8. Yol haritası ve kabul kriterleri

### Faz 0 — Ölçüm (1 sprint, kod değişikliği yok)
- `androidApp/build.gradle.kts` release R8 + `:benchmark` / `:baselineprofile` iskeleti; 4 Macrobenchmark senaryosu: sohbet açılışı, 100/500/1000 satır fling, 1 yeni mesaj, fotoğraf upload'ı.
- `-Pmetochat.composeReports=true` ile mevcut `*-composables.txt` / `*-classes.txt` çıktısı alınır; `MessageList`, `MessageBubble`, `ChatScreen` için `restartable skippable` durumu **ölçülür**.
- Layout Inspector + System Trace ile tek mesaj geldiğinde mevcut satırların recomposition sayısı kaydedilir (§12.3 hedefi: **0**).
- **Çıkış:** sayısal baseline. Bu olmadan hiçbir "düzeltildi" iddiası kabul edilmemeli.

### Faz 1 — P0 hızlı kazançlar (düşük risk, yüksek getiri)
1. F01: `items()` + koşullu satırların mapper'a taşınması + lambda/modifier hoisting.
2. F04: `distinctUntilChanged` / tetikleyici akışların ayrılması / `timeline` dedup.
3. F03/1: yapısal key ile erken `distinctUntilChanged`.
4. F09: `ImmutableSet`, O(1) index map, `unseenCount` O(1).
5. F12: R8 + profiller (Faz 0 ile paralel).

**Kabul:** yeni mesaj senaryosunda mevcut satır recomposition'ı 0; `MessageList` DSL süresi N'den bağımsız; `state` emission sayısı "veri değişmedi" durumunda 0.

### Faz 2 — Mimari ayrım (orta risk)
6. F02: state bölünmesi + lambda provider'lar.
7. F03/2 + F07: satır kimliği cache'i, inkrementel `buildChatItems`, decrypt cache'in UI modeline taşınması.
8. F08: koşullu animasyon / gated `onGloballyPositioned` / hoisted row style.
9. F10: progress state holder'larının ayrılması, `publish` diff'i.
10. F11: bookkeeping'in composition dışına alınması, cache küçültme.

**Kabul:** "yazıyor…" değişiminde mesaj listesi 0 recomposition; upload sırasında `buildChatItems` çağrı sayısı ≤ 2; 1000 satırlık sohbette 60/120 Hz frame bütçesi.

### Faz 3 — Veri katmanı ve pencere (yüksek risk, uzun vadeli)
11. F05: coalescing + delta broadcast + `storedKeys()` sınırlama.
12. F06: sabit boyutlu pencere / KMP Paging 3 değerlendirmesi + `PagingSource` + `insertSeparators`.
13. F13: presence/typing ayrımı (F02 ile birlikte gelir).

**Kabul:** 300 mesaj / 83 saniyelik burst testinde `buildChatItems` toplam çalışma süresi ve frame time sabit kalır (Vera'nın ölçtüğü gibi [15](https://github.com/bentsignal/vera/pull/255)); bellek kullanımı N ile değil pencere boyutuyla sınırlı.

### Faz 4 — Kalıcı regresyon kapısı
- CI: Compose compiler raporları + Macrobenchmark `FrameTimingMetric` + JankStats eşikleri; §12.3 tablosu otomatik doğrulanır.
- Her yeni mesaj tipi (ADR 0002 "new message kinds") için "satır kimliği korunuyor" unit testi.

---

## 9. Ölçüm ve doğrulama planı (cihaz gerektiren adımlar)

| Araç | Ne ölçülür | Nasıl | Eşik |
| --- | --- | --- | --- |
| **Macrobenchmark `FrameTimingMetric`** | sohbet açılışı, fling (50/200/1000 satır), mesaj burst'ü, upload | release + R8 + Baseline Profile, gerçek cihaz, `CompilationMode.Partial` | p95 frame < 16,67 ms @60 Hz / < 8,33 ms @120 Hz; `frameOverrunMs` p95 ≈ 0 |
| **Layout Inspector — Highlight Recompositions** | tek yeni mesaj, typing toggle, presence tick, upload %1 | "Highlight recompositions" açık, kayıt | mevcut satırlar **0**; sadece yeni satır + container |
| **Compose compiler reports** | `restartable skippable`, `stable` modeller | `./gradlew assemble -Pmetochat.composeReports=true`; `build/compose-reports/*-composables.txt`, `*-classes.txt` | R-PERF-4: tüm UI modelleri `stable` |
| **System Trace / Perfetto** | Main thread'de `buildChatItems`, `arrivals.publish`, `bursts.update`, `boundsInRoot`, GC | `adb shell perfetto` / Android Studio Profiler, `Trace.beginSection` ile işaretle | 8 ms bütçede O(N) blok yok; GC pause yok |
| **JankStats / FrameData** | üretimde jank oranı | `JankStats` + `PerformanceMetricsState` | hedef cihaz sınıfına göre % jank eşiği |
| **Bellek / Heap** | `MessagesState` × 2 kopya × 4 sohbet | Memory Profiler, 1000 satır + 4 sohbet gezintisi | pencere boyutuyla sınırlı, doğrusal artış yok |
| **Ağ** | sinyal başına RPC sayısı | Supabase log + `Logger.withTag("KeysetPager")` | burst sırasında sinyal başına ≤ 1 delta isteği |
| **Debug vs release ayrımı** | yanlış teşhis riski | aynı senaryoyu debug ve release'de ölç | yargı **yalnızca release** [8](https://developer.android.com/training/wearables/compose/performance) |

**Önemli:** İlk composition maliyeti ile recomposition maliyeti ayrı ölçülmelidir. Topluluk analizi, jank'ın çoğu zaman "recomposition sayısı temiz görünmesine rağmen" **viewport'a yeni giren satırın soğuk composition'ı**ndan (satır başına 15–25 ms) kaynaklandığını gösterir [21](https://daily.dev/posts/why-your-lazycolumn-is-still-janky-bg3pqalie). F08 tam bu kategoriye girer; bu yüzden "satır mount süresi" ayrı bir metrik olmalı (Vera: 4,3 → 2,9 ms [16](https://github.com/bentsignal/vera/pull/258)).

---

## 10. Risk ve regresyon listesi

| Risk | Nereden | Önlem |
| --- | --- | --- |
| E2EE plaintext'in yanlış cache'lenmesi (key değişince eski plaintext gösterilmesi) | F03/F07 | `SealedTimelineOpener`'ın `keyState` + `sealedContent` koşulunu UI cache'ine de taşı; `invalidate()` aynı anda UI cache'ini de temizlesin; `DecryptMessageUseCaseSecurityTest` genişletilsin |
| `key` değişirse scroll konumu / animasyon bozulur | F01 | `key = "senderId:clientId"` korunur; `MessageArrivalsTest`, `docs/reviews/2026-10-30-message-motion.md` senaryoları |
| "Yeni mesaj" çizgisi / gün ayırıcısının mapper'a taşınması gruplama hataları | F01/F03 | `ChatItemsMapperTest`'e divider/unread vakaları; inkrementel üretimde komşu ±2 satırı da yeniden hesapla |
| Coalescing sonrası offline-first "kaçan değişiklik" | F05 | join/reconnect → tek tam reconcile korunur; `paging_state.anchor` ve `CHANGES_CURSOR` ile idempotent delta; `KeysetPagerTest`, `OfflineFirstMessageRepositoryTest` |
| Sabit pencere → arama sonucuna jump / medya galerisi bozulması | F06 | jump için ayrı "fetch around messageId" use case'i; `ChatScreen.kt:418–443` yeniden tasarlanır |
| State bölünmesi → tutarsız ara frame (ör. header yeni, liste eski) | F02 | tek source of truth korunur; yalnızca sunum bölünür; `ChatUiState`'i tamamen silmek yerine geriye dönük uyumlu `derived` bırakılabilir [11](https://developer.android.com/topic/architecture/ui-layer/state-production) |
| R8 açılınca serializers / Haze shader / reflection kırılması | F12 | `proguard-rules.pro` + `keep` kuralları, üç platformda smoke test |
| Animasyonların "kaldırıldı" sanılması | F08 | Koşullu kurulum: davranış aynı, sadece hareketsiz satırda nesne yok — Vera PR #258 ile aynı [16](https://github.com/bentsignal/vera/pull/258) |
| **Liquid Glass'ın etkilenmesi** | — | §11: bu rapor cam katmanına hiç dokunmaz; tüm değişiklikler composition/veri katmanındadır |

---

## 11. Kapsam dışı / sabit kısıt: Liquid Glass

Kullanıcının koyduğu kısıt **raporun tamamında korunmuştur**:

- `core:designsystem` içindeki `glassFill`, `hazeGlass`, `hazeBlur` fallback, `metoBackdropSource`, `MetoGlassFab`, Haze bağımlılıkları, shader/AGSL, blur yarıçapı, backdrop state ve component'lerin cam kullanımı hakkında **hiçbir inceleme yapılmamış, hiçbir öneri verilmemiştir**.
- ADR 0010'daki "runtime shader desteklenmeyen Android < 33 için frosted fallback" kararı da dâhil olmak üzere tasarım kararları olduğu gibi kalır.
- Bu raporun bulgularının tamamı **composition, state üretimi, coroutine/Flow, veri katmanı ve build yapılandırması** katmanlarındadır; bunlar cam efektinin bulunduğu *draw* katmanının **üstünde (upstream)** yer alır. Başka bir deyişle: cam maliyeti sabit bir maliyet olarak kalır; bu rapor, ona **ek olarak** her olayda tekrarlanan O(N) maliyeti ortadan kaldırmayı hedefler.
- Pratik anlamı: F01–F13 düzeltildiğinde cam efektinin görünümü, sayısı, shader'ı veya component kullanımı **değişmez**; yalnızca arkasındaki listenin gereksiz yere yeniden kurulması sona erer.
- Ölçüm yapılırken (§9) cam maliyetini ayrı bir sabit baseline olarak kaydetmek, "kazanımın nereden geldiğini" kanıtlamak için faydalıdır; bu, camı değiştirmek anlamına gelmez.

---

## 12. Kaynakça

**Resmi vendor dokümanları**
1. [1](https://developer.android.com/develop/ui/compose/performance/bestpractices) Android Developers — *Follow best practices* (remember, lazy keys/contentType, derivedStateOf, defer reads, backwards writes).
2. [2](https://developer.android.com/develop/ui/compose/performance) Android Developers — *Jetpack Compose performance* (genel çerçeve).
3. [3](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/skill) Android Developers — *Jetpack Compose performance optimization skill* (lazy layout kuralları, CompositionLocal hoisting, backwards write, "composable'ları ucuz yapın").
4. [4](https://developer.android.com/agents/skills/jetpack-compose/jetpack-compose-performance/references/state-and-stability) Android Developers — *State, snapshots, and stability optimization* (ImmutableList O(N) equals, `onGloballyPositioned`, phase deferral).
5. [5](https://developer.android.com/develop/ui/compose/lists) Android Developers — *Lazy lists and lazy grids* (item keys, `animateItem`, large data-sets/paging, contentType, measuring performance).
6. [6](https://developer.android.com/develop/ui/compose/quick-guides/content/lazily-load-list) Android Developers — *Lazily load data with lists and Paging*.
7. [7](https://developer.android.com/topic/performance/baselineprofiles/overview) Android Developers — *Baseline Profiles overview* (R8 zorunluluğu, ~%30 hız).
8. [8](https://developer.android.com/training/wearables/compose/performance) Android Developers — *Compose performance* (release build ile ölçüm, debug cezası, Macrobenchmark).
9. [9](https://developer.android.com/codelabs/jetpack-compose-performance) Android Developers — *Practical performance problem solving in Jetpack Compose* (scroll sırasında recomposition gereksizdir).
10. [10](https://developer.android.com/develop/ui/compose/performance/phases) Android Developers — *Compose phases and performance*.
11. [11](https://developer.android.com/topic/architecture/ui-layer/state-production) Android Developers — *UI state production*.
12. [12](https://kotlinlang.org/docs/coroutines-flow-operators.html) Kotlin — *Flow operators* (`combine`, `distinctUntilChanged`, `flowOn`, `conflate`).
13. [13](https://android-developers.googleblog.com/2020/07/getting-on-same-page-with-paging-3.html) Android Developers Blog — *Getting on the same page with Paging 3*.
14. [23](https://developer.android.com/jetpack/androidx/releases/paging) Android Developers — *Paging release notes* (`itemKey` / `itemContentType`).
15. [25](https://developer.android.com/blog/posts/leveling-guide-for-your-performance-journey) Android Developers Blog — *Leveling Guide for your Performance Journey*.
16. [26](https://developer.android.com/develop/ui/compose/state-hoisting) Android Developers — *Where to hoist state* (chat örneği: `MessagesList` + `LazyListState`).

**Profesyonel chat / üretim case study'leri**
17. [14](https://segmentfault.com/a/1190000040866332/en) Rongyun IM teknik ekibi / JackJiang — *IM "message" list lagging optimization practice* (kısmi refresh, `onBindViewHolder` temizliği, ViewHolder havuzu, layout sadeleştirme, 16,67 ms bütçesi).
18. [15](https://github.com/bentsignal/vera/pull/255) Vera PR #255 — *Make the message list hold up under a burst of messages* (300 mesaj/83 s; 55–66 → < 1 satır/update; query pacing, markRead throttle, window model).
19. [16](https://github.com/bentsignal/vera/pull/258) Vera PR #258 — *Message list: cheap rows, no jumps, firehose mode* (4,3 → 2,9 ms/satır; 26 → 0 yavaş frame).
20. [17](https://github.com/CherryHQ/cherry-studio-app/pull/1104) Cherry Studio PR #1104 — *keep settled rows still while an answer streams* (settled satır ~94 → 1 render; id bazlı row context).
21. [18](https://github.com/bentsignal/vera/pull/102) Vera PR #102 — *Rebuild the message list* (nesne kimliği korunarak ~6 satır/güncelleme).
22. [35](https://github.com/bentsignal/vera/pull/275) Vera PR #275 — *Native message list: Android (RecyclerView)* (native list + frame ölçümleri, scroll anchor).
23. [30](https://github.com/OpenHands/OpenHands/issues/17817) OpenHands issue #17817 — *Virtualize the conversation message list for very long conversations* (bounded mounted rows).
24. [29](https://medium.com/@asankitkumar8130/building-whatsapp-style-chat-pagination-with-application-level-caching-in-kotlin-multiplatform-9248dd6a1620) — WhatsApp benzeri KMP chat pagination (Room + Flow + sayfalı yükleme).
25. [24](https://learn.teamzlab.com/lessons/android-interview-mastery/54-recyclerview-vs-lazycolumn-legacy-vs-modern-ui-tradeoffs.html) — WhatsApp / Google Messages için RecyclerView + view-type havuzu tarifi (ikincil kaynak).
26. [34](https://thelinuxcode.com/recyclerview-in-android-2026-a-practical-performancefirst-guide-with-a-complete-example/) — `ListAdapter`/`DiffUtil` arka plan diff'i (ikincil kaynak).

**KMP / topluluk teknik kaynakları**
27. [31](https://github.com/cashapp/multiplatform-paging) Cash App — *multiplatform-paging* (Paging 3 API'sinin KMP'ye taşınması).
28. [32](https://medium.com/@kmpbits/fuel-strategy-paging-in-compose-multiplatform-kmp-bits-c238a239219d) KMP Bits — *Paging in Compose Multiplatform* (`collectAsLazyPagingItems`, `itemKey`, `itemContentType`).
29. [27](https://patrickjackson.dev/case-studies/readthat/kotlin-flows/) — *Kotlin Flows in Practice* (pahalı türetmeden önce yapısal `distinctUntilChanged`).
30. [28](https://shakilbd.medium.com/flows-vs-coroutines-in-kotlin-the-complete-practical-guide-053b10d2f368c) — *Flows vs Coroutines* ("her emission bir UI invalidation sinyalidir").
31. [19](https://dev.to/sivavishnu_r_1ee8971ed42d/lazycolumn-under-the-hood-lazylayout-slot-reuse-and-the-failure-modes-that-ship-to-production-d1d) — *LazyColumn Under the Hood* (interval'lar, slot reuse, contentType).
32. [20](https://dev.to/myougatheaxo/lazycolumn-performance-optimization-key-contenttype-recomposition-control-5h3b) — *LazyColumn Performance Optimization* (key/contentType/stability kontrol listesi).
33. [21](https://daily.dev/posts/why-your-lazycolumn-is-still-janky-bg3pqalie) — *Why Your LazyColumn Is Still Janky* (ilk composition maliyeti, debug/release, resim decode).
34. [22](https://www.reddit.com/r/androiddev/comments/1fzijqw/long_list_in_jetpack_compose_freeze_the_ui/) r/androiddev — döngü içinde tek tek `item()` eklemenin `items()`'dan yavaş olduğu tartışması (topluluk kanıtı, düşük otorite).
35. [33](https://stackoverflow.com/questions/70592694/laggy-lazy-column-android-compose) Stack Overflow — debug build'in Compose listelerinde aşırı yavaşlığı (topluluk kanıtı, düşük otorite).

**Dahili kaynaklar (depo)**
- `PROJECT_RULES.md` §12 (R-PERF-1…12, §12.3 ölçülebilir hedefler).
- `docs/adr/0002-messaging-architecture.md`, `0004-offline-first-pagination.md`, `0007-self-healing-realtime.md`, `0010-liquid-glass.md`, `0046-group-member-read-receipts.md`, `0048-e2ee-messaging.md`, `0060-default-encrypted-chat-security-ux.md`.
- `docs/reviews/2026-10-25-e2ee-multidisciplinary-review.md:121,133`, `docs/reviews/2026-10-30-message-motion.md`, `docs/reviews/2026-11-06-media-reentry-cache-analysis.md`.
- `MetoChat_Profesyonel_Denetim_2026-10-30.md` (F04: CI/yayın kapısı bulgusu, bu raporun F12'siyle uyumlu).

---

## 13. Ek: bulgu → dosya/satır dizini

| Bulgu | Dosya : satır |
| --- | --- |
| F01 | `feature/chat/impl/.../ui/component/MessageList.kt:250, 288, 293, 298, 316, 337–403`; `MessageArrivals.kt:36–45,80–86`; `MessageBurst.kt:759–880` |
| F02 | `ChatContract.kt:184–225`; `ChatScreen.kt:231, 351, 687–710`; `ChatViewModel.kt:384–406, 569–645` |
| F03 | `ChatViewModel.kt:417–424, 428–459, 478, 488–542`; `ui/model/ChatItemsMapper.kt:67–190`; `core/domain/.../SealedTimelineOpener.kt:87–146` |
| F04 | `core/data/message/OfflineFirstMessageRepository.kt:264–293, 1119–1149, 1154–1170` |
| F05 | `core/data/paging/KeysetPager.kt:130–156, 228–260`; `OfflineFirstMessageRepository.kt:1090–1117`; `supabase/migrations/20261008200000_messaging.sql:110–130` |
| F06 | `KeysetPager.kt:116, 160–171, 184–209, 289–300`; `OfflineFirstMessageRepository.kt:191–196, 1811–1814`; `core/database/dao/MessageDao.kt:16–20, 48–49` |
| F07 | `SealedTimelineOpener.kt:104–145`; `ChatItemsMapper.kt:115–152`; `ChatViewModel.kt:519–532` |
| F08 | `MessageBubble.kt:178–460, 580–810`; `MessageList.kt:157–200`; `MessageGestures.kt:62–185`; `MessageBurst.kt:745–757` |
| F09 | `MessageList.kt:267, 298`; `ChatScreen.kt:397–407, 418–443, 774`; `MessageCallbacks.kt:37`; `ChatItemsMapper.kt:44–52` |
| F10 | `OfflineFirstMessageRepository.kt:1313, 1355–1359, 1785–1786`; `ChatViewModel.kt:2497–2502`; `MediaDownloads.kt:86–119`; `AudioPlayback.kt:219–255`; `ImageAlbum.kt:341–345`; `StickerBody.kt:62–80` |
| F11 | `MessageList.kt:288–330, 341`; `MessageArrivals.kt:48–66`; `ChatViewModel.kt:528–532`; `ChatOpeningCache.kt:70–80` |
| F12 | `androidApp/build.gradle.kts:50–58`; `settings.gradle.kts`; `KmpComposeConventionPlugin.kt:30–37`; `PROJECT_RULES.md:963–970` |
| F13 | `core/ui/time/PresenceStatusLabel.kt:78–…`; `core/data/presence/SupabasePresenceRepository.kt:184–199`; `ChatViewModel.kt:547–566, 2595–2613` |

---

*Rapor sonu. Bu belge teşhis + araştırma amaçlıdır; üretim kodu değiştirilmemiştir. Uygulama kararı ve sıralama §8'deki ölçüm fazının çıktısına bağlanmalıdır.*
