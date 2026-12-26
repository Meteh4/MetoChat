# Mesaj İletme (Forward) — Kıdemli Analist İncelemesi

> **Superseded note (2026-10-25, English per R-LANG-6):** the `MC017 → MessageError.Blocked → chat_error_blocked` chain cited below no longer renders a block-specific string. [ADR 0029 §3](../adr/0029-contact-info.md) was amended: the sender sees a generic failure and `Blocked` is logged in `core:data`. See the [2026-10-25 review](2026-10-25-blocked-refusal-privacy-review.md) and [analysis](2026-10-25-blocked-refusal-privacy-analysis.md).

**Tarih:** 2026-10-21 · **Dal:** `arena/180a60b1-metochat` (`5a8e815`) · **Kapsam:** ADR 0005 §8, `supabase/migrations/20261029120000_forward_message.sql`, `core:domain` (`MessageActionPolicy`, `ForwardMessageUseCase`, `MessageRepository`), `core:network`, `core:data` (`OfflineFirstMessageRepository`), `feature:chat:impl` (`ui/forward/*`, `MessageActionsSheet`, `ChatViewModel`, navigasyon, string'ler, preview'lar, testler).

**Yöntem:** Tamamen statik inceleme + şema çapraz doğrulaması. Bu sandbox'ta JVM/Gradle/kotlinc yok (GitHub release asset host'ları kapalı) ve bağlı bir Supabase projesi yok; dolayısıyla **derleme, `allTests`, `spotlessCheck`, `detekt` ve `supabase db push` çalıştırılamadı**. Aşağıdaki her bulgu dosya:satır kanıtına dayanır; "kesin" olarak işaretlenenler şema/kod okumasıyla doğrulanmıştır, "risk" olarak işaretlenenler çalıştırılarak teyit edilmelidir.

---

## 1. Yönetici özeti

Özellik **UI/ViewModel katmanında yayına yakın kalitede**; `core:data` katmanında orta; **SQL katmanında yayına hazır değil**. Migration bugünkü hâliyle uygulanırsa:

1. **Doğrudan (direct) sohbete her iletim çalışma zamanında patlar** — migration'ın blok kontrolü var olmayan bir kolonu (`user_blocks.blocked_at`) sorguluyor. *(Kesin, P0-1)*
2. **Medyalı her iletim `unique_violation` ile patlar** — `message_attachments.storage_path` üzerinde hâlâ yürürlükte olan bir UNIQUE kısıtı var; "aynı path'i kopyala" tasarımı bu kısıtla fiziksel olarak çelişiyor. *(Kesin, P0-2)*
3. **RPC PostgREST'te görünmeyebilir** — migration, repodaki 8 fonksiyon migration'ının hepsinde bulunan `notify pgrst, 'reload schema';` ile bitmiyor; `supabase/README.md` §7'de bunun ürettiği hata (`PGRST202`) troubleshooting satırı olarak zaten belgelenmiş. *(Kesin ihlal, P0-3)*

Üçü de kullanıcının göreceği hata "Bir şeyler ters gitti" (`MessageError.Unknown`) olur; yani özellik **hiç çalışmıyor** gibi görünür. Bu yüzden öneri: **migration'ı uygulamayın, PR'ı bu hâliyle merge etmeyin.**

Buna karşılık tasarımın taşıyıcı kararları doğru ve korunmalı: iletilen mesaj normal bir `messages` satırı olduğu için `handle_message_inserted` (son mesaj/etkinlik + realtime sinyalleri) ve `handle_message_notification` (push) **trigger üzerinden kendiliğinden** çalışıyor; `send-push` Edge Function'ı `kind`/`body`/`attachment` okuduğu için push önizlemesi de doğru üretiliyor. UI tarafı (MVI, tek `combine`, R-PAGE-8 arama semantiği, çift dokunuş koruması, app-wide toast, `onClose = goBack`) repodaki olgun desenleri birebir izliyor.

**Kritik karar (D1, §6):** "Aynı path + RLS" mi, "istemci tarafında draft olarak yeniden gönderim" mi? Aşağıdaki P0-2 ancak bu kararla kapanır; benim önerim **B/C karma**: dosyası olmayan türler (text, location, poll, bundled sticker) RPC ile, medyalı türler mevcut `MessageDraft` + outbox yolu ile. Gerekçe ve maliyet tablosu §6'da.

### Bulgu özeti

| ID | Önem | Katman | Bulgu (tek satır) |
| --- | --- | --- | --- |
| P0-1 | Blokaj | SQL | `user_blocks.blocked_at` yok → direct sohbete iletim çalışma zamanında `42703`; kontrol zaten gereksiz (trigger var) |
| P0-2 | Blokaj | SQL/Şema | `message_attachments_storage_path_key unique (storage_path)` → her medya iletimi `23505`; elde exception dalı yok |
| P0-3 | Blokaj | SQL/Deploy | `notify pgrst, 'reload schema';` yok → `PGRST202` riski; kuyruk bölümü repo konvansiyonuna uymuyor |
| P1-1 | Yüksek | core:data | `client_id` her denemede yeni → timeout sonrası tekrar deneme **çift mesaj** üretir (outbox'taki sabit id deseninin tersi) |
| P1-2 | Yüksek | Dokümantasyon | ADR 0005 §8: "download→re-upload fallback" ve "outbox'ta kuyruklanır (R-OFF-5)" iddiaları kodda yok ve R-OFF-10'a aykırı |
| P1-3 | Yüksek | core:domain | `ForwardMessageUseCase`'in policy kontrol eden overload'u üretimde **hiç çağrılmıyor**; id overload'unun KDoc'u yanlış |
| P1-4 | Yüksek | Ürün/UX | Arşivlenmiş sohbetler seçicide yok ve aramada "No chats found" dönüyor → yanıltıcı, erişilemeyen hedef |
| P1-5 | Yüksek | Ürün/Veri | "Herkes için sil" ile iletilmiş kopyanın ilişkisi tanımsız (baytlar silinemiyor, alıcı içeriği tutuyor) |
| P1-6 | Yüksek | SQL/Perf | `has_chat_media_reference`'ta `thumbnail_path` indeksiz `OR` → Storage listelemede satır başına sequential scan |
| P1-7 | Yüksek | Test | `core:data`'da `forwardMessage` testi yok (kardeş aksiyonların 35 testi var); fake remote hata durumlarını simüle etmiyor |
| P1-8 | Orta | Dokümantasyon | `supabase/README.md` §4 RPC tablosu + push diyagramı + `message_attachments` satırı güncellenmedi |
| P2-1..10 | Cila | çeşitli | Optimistic write deseni, migration dili, `MessageActionsSheet` KDoc, toast aksiyonu, prefetch, iptal davranışı, `reply_to_id`/provenance kararları, SQL test altyapısı |

---

## 2. P0 — Yayını bloklayan bulgular

### P0-1 · Blok kontrolü var olmayan kolonu okuyor ve mimari kurala aykırı

**Kanıt.** `supabase/migrations/20261029120000_forward_message.sql:146-165`:

```sql
if exists (
    select 1 from information_schema.tables where table_schema = 'public' and table_name = 'user_blocks'
) then
    -- Dynamic check via existence of block row without unblocked_at.
    if exists (
        select 1 from public.user_blocks ub
        where ub.blocked_at is not null and ub.unblocked_at is null   -- ← böyle bir kolon yok
```

Gerçek şema (`20261025120000_user_relationships.sql:17-25`): `user_blocks(blocker_id, blocked_id, created_at, unblocked_at)` — **`blocked_at` yok**. PL/pgSQL kolonları çalışma zamanında bağladığı için migration sorunsuz uygulanır, ilk direct-chat iletiminde `42703 undefined_column` fırlar. `forward_message`'ta exception dalı olmadığı için hata `MessageError.Unknown`'a map edilir → kullanıcı "Bir şeyler ters gitti" görür. Yani **direct sohbete iletim %100 çalışmaz**; grup sohbetleri bu dala girmediği için çalışır (bu da hatayı testte gizler).

İkinci ve daha önemli nokta: bu blok **zaten gereksiz**. `20261025120000_user_relationships.sql:123-149`'da `refuse_blocked_direct_message()` BEFORE INSERT trigger'ı (`messages_refuse_blocked`) `users_block_each_other(new.sender_id, other)` ile `MC017` üretiyor ve `forward_message`'ın yaptığı `insert into public.messages` bu trigger'ı tetikliyor. `PROJECT_RULES.md` §8.3 bunu açıkça kurala bağlamış: *"Blocks are enforced by triggers, not by the clients."* Ayrıca `information_schema.tables` ile "tablo varsa kontrol et" yaklaşımı **fail-open**'dur ve yorum satırları ("We reuse the is_user_blocked helper if present", "fail open for groups") hem yanlış bir yardımcı adından (`is_user_blocked` değil, `users_block_each_other`) söz ediyor hem de repo diline uymuyor.

**Düzeltme.** Satır ~138-170 arasındaki tüm blok-kontrol bölümünü **sil**; `MC017`'yi trigger'a bırak. ADR 0005 §8'deki "and a target the caller may write to (`MC017` when blocked)" cümlesini "the `messages_refuse_blocked` trigger refuses the insert with `MC017` while either side has blocked the other" olarak düzelt. İstemci tarafı hazır: `MC017 → MessageError.Blocked → chat_error_blocked` (`ForwardMessages.kt:30`).

**Doğrulama.** Engelli bir çiftte direct sohbete iletim → toast "blocked" metni; Logcat'te `MC017`, `42703` değil.

---

### P0-2 · "Aynı path" tasarımı yürürlükteki UNIQUE kısıtıyla çelişiyor

**Kanıt.** `20261009120000_media_messages.sql:91`:

```sql
constraint message_attachments_storage_path_key unique (storage_path)
```

Hiçbir migration bunu düşürmüyor (tüm `drop constraint` satırları tarandı: `messages_body_not_blank`, `messages_body_by_kind`, `messages_location_by_kind`, `profiles_display_name_check`, `sticker_pack_items_*`). Migration'ın kopyalama adımında (`20261029120000_forward_message.sql:181-188`) aynı `storage_path` ikinci bir satıra yazılıyor:

```sql
insert into public.message_attachments (message_id, position, storage_path, …)
select saved_id, a.position, a.storage_path, … from public.message_attachments a where a.message_id = p_source_message_id
```

→ **image / multi_image / video / audio / audio_file / document / yüklenmiş sticker** iletimlerinin hepsi `23505 unique_violation`. Exception dalı olmadığı için yine `Unknown`. Sadece dosyası olmayan türler (text, location, poll, bundled sticker — `MessagePreparer.kt:152` bunlar için upload yapmıyor) çalışır.

Bu bir yazım hatası değil, **tasarım kararı eksikliği**: ADR 0005 §8 seçenek (2) için "Requires relaxing the Storage read policy and bypassing the folder check" diyor; üçüncü ve en zor gereksinimi (UNIQUE kısıtı) hiç anmıyor. Üstelik kısıt tek başına bir ayrıntı değil, üç yerin dayanağı:

- `PROJECT_RULES.md` §8.3: *"`message_attachments` (one row per file, ADR 0003)"* ve `supabase/README.md:175`: *"One row per file of a message"*.
- `send_message`'ın `unique_violation` dalı (`20261022120000_gif_stickers.sql`, "or a file was reused" → `MC008`): aynı dosyanın iki mesaja takılmasını bu kısıt engelliyor.
- "Herkes için sil" temizliği: `delete_message_for_everyone` path'leri döndürüp attachment satırlarını siliyor (`20261011120000_message_actions.sql:635-642`), istemci dosyaları best-effort siliyor (`OfflineFirstMessageRepository.kt:293-298`), Storage DELETE policy'si ise *"hiçbir attachment satırı referans vermiyorsa"* silmeye izin veriyor (`20261009120000_media_messages.sql:209-221`). Kısıt düşerse bu üçlü yeni bir anlam kazanır (bkz. P1-5).

**Düzeltme (karar gerekmekle birlikte en düşük riskli yol).** Aşağıdaki üç seçenekten biri; §6'da maliyetleriyle karşılaştırıldı.

- **(A) Migration'ı kaldır, iletmeyi istemciye al:** medya için `DownloadMediaUseCase` → `MessageDraft` → mevcut `send_message` + outbox yolu. Şema değişmez, kısıt korunur, silme semantiği korunur, offline çalışır, `client_id` outbox satırında sabit kaldığı için P1-1 de kendiliğinden kapanır. Maliyet: her iletmede dosya bir kez daha yüklenir (bayt + bant genişliği), ADR 0014'ün "iki sohbet tek indirme" kazancı kaybolur.
- **(B) Karma (öneri):** `forward_message` yalnızca dosyası olmayan türleri kopyalar (attachment/poll kopyası kalır, **attachment kopyası silinir**); medyalı türler (A) yoluyla gider. Tek round-trip ve tam sadakat common case'te korunur, şema riski sıfırdır.
- **(C) Tam dedup (tasarlandığı gibi):** kısıtı bilinçli olarak gevşet + silme semantiğini düzelt + dokümantasyonu güncelle:
  ```sql
  alter table public.message_attachments drop constraint message_attachments_storage_path_key;
  create index message_attachments_storage_path_idx on public.message_attachments (storage_path);
  create index message_attachments_thumbnail_path_idx on public.message_attachments (thumbnail_path) where thumbnail_path is not null;
  ```
  ve `delete_message_for_everyone`'ın döndürdüğü path listesini "başka hiçbir mesaj referans vermiyorsa" koşuluna bağla (böylece istemci reddedilecek bir silme denemez, `OfflineFirstMessageRepository.kt:294`'teki "an orphaned file is invisible" yorumu doğru kalır). Ardından `PROJECT_RULES.md` §8.3, `supabase/README.md:175`, ADR 0003 ve ADR 0005 §8 "one row per file" ifadesini "one row per (message, file); a file can be referenced by several messages" olarak değiştir. **Ürün onayı şart:** "herkes için sil" artık başka bir sohbetteki kopyayı silmez (P1-5).

Her durumda `forward_message`'a `send_message`'taki gibi bir `exception when unique_violation` dalı eklenmeli (idempotent retry'ı `(sender_id, client_id)` üzerinden doğru yorumlasın, ham `23505` sızmasın).

**Doğrulama.** SQL editöründe:
```sql
select conname from pg_constraint
 where conrelid = 'public.message_attachments'::regclass and contype = 'u';
```
Karar sonrası bir fotoğrafı A sohbetinden B sohbetine ilet → B'de balon açılıyor, Storage'da tek nesne (C) veya ikinci nesne (A/B) → Logcat'te `23505` yok.

---

### P0-3 · Şema cache yenilenmiyor ve kuyruk bölümü konvansiyona uymuyor

**Kanıt.** Fonksiyon ekleyen migration'ların **8/8'i** `notify pgrst, 'reload schema';` ile bitiyor: `20261015120600:679`, `20261015120800:805`, `20261016120000:809`, `20261020120000:50`, `20261025120000:348`, `20261027120000:434`, `20261028120000:520` (+ `20261015120500` yalnızca bunun için var). `20261029120000_forward_message.sql` 213. satırda `comment on function …` ile bitiyor; `notify` yok. `supabase/README.md:480` bu eksikliğin ürettiği gerçek arızayı belgeliyor: *"Groups fail to refresh with `PGRST202` … even though the migration is listed as applied → the RPCs may be missing from PostgREST's schema cache."*

Ayrıca kuyruk yapısı repo kalıbından sapmış: `revoke/grant` (satır 203-204) dosyanın sonundaki **boş** bir "-- 3. Privileges" başlığının *üstünde* kalmış; o başlığın altındaki yorum ("No direct grant needed beyond earlier") satır 50-51'de zaten yapılmış grant'ı anlatıyor ve yanlış yerde duruyor. Karşılaştırma: `20261028120000_conversation_archive.sql`'in kuyruğu = `comment on function` → başlıklı Privileges bölümü (revoke'lar, grant'lar) → `notify pgrst`.

**Düzeltme.** Kuyruğu şu sıraya getir:
```sql
-- 3. Privileges: the RPC is for signed-in users only
revoke execute on function public.forward_message(uuid, uuid, uuid) from public, anon;
grant execute on function public.forward_message(uuid, uuid, uuid) to authenticated;

comment on function public.forward_message(uuid, uuid, uuid) is
    'Copies an active message into another conversation of the caller with a fresh client id (ADR 0005 §8).';

notify pgrst, 'reload schema';
```
(`has_chat_media_reference` grant'ları Storage policy'sinin yanında, satır 50-51'de kalabilir; bu repo'da policy ile aynı bölümde durması daha okunur.)

**Doğrulama.** `supabase db push` sonrası `select forward_message(null,null,null);` → `MC008` (yani fonksiyon görünür), istemciden iletim → `PGRST202` yok.

---

## 3. P1 — Merge öncesi kapanması gerekenler

### P1-1 · Retry çift mesaj üretir (idempotency kâğıt üstünde)

`OfflineFirstMessageRepository.kt:357`: `remote.forwardMessage(source, target, newClientId())` — `newClientId` her çağrıda yeni UUID üretir (`:130`) ve **hiçbir yere yazılmaz**. RPC timeout olur ama sunucu commit ederse istemci `Failure` döner; kullanıcı tekrar denerse yeni `client_id` ile **ikinci bir kopya** oluşur. Migration'daki `(sender_id, client_id)` idempotency dalı bu yüzden asla işe yaramaz. Karşılaştırma: gönderim yolu `client_id`'yi outbox satırında saklar (`:227`) ve `failedMessageCanBeRetriedWithoutDuplicates` testi bunu kilitler.

**Düzeltme.** Ya (a) iletmeyi outbox'a bir "forward" işi olarak yaz (kalıcı `client_id`, yeniden deneme aynı id ile) ya (b) P0-2 seçeneği A/B'ye geç (draft yolu bunu bedavaya verir) ya da (c) "en fazla bir kez" davranışını açıkça kabul edip ADR'a yaz ve UI'da ikinci dokunuşu `inFlight` korumasıyla sınırla (bugünkü koruma yalnızca *eşzamanlı* çift dokunuşu engeller, sıralı yeniden denemeyi engellemez). Hangisi seçilirse seçilsin test eklenmeli (P1-7).

### P1-2 · ADR 0005 §8 kodun yapmadığı iki şeyi iddia ediyor

`docs/adr/0005-message-actions.md:117-119`: *"If `forward_message` is unavailable, the client falls back to (1): download the source bytes … so forwarding remains offline-capable (queued in the outbox like any send, R-OFF-5)."*

- Kodda böyle bir fallback **yok** (`OfflineFirstMessageRepository.forwardMessage` tek yol: RPC).
- Offline davranış iddia edilenin tersi: `runAction` (`:426-427`) offline'da derhâl `MessageError.Network` döner. Doğru kural **R-OFF-10** ("sunucunun güncel durumuna bağlı aksiyonlar online-only'dir; offline'da kuyruklanmaz, hemen network hatası verir") ve `MessageRepository.forwardMessage`'ın KDoc'u bunu zaten doğru yazıyor ("online-only … like edit/delete/react"). Yani ADR, arayüz dokümanıyla çelişiyor.
- `:121` "Polls are forwarded via `create_poll` semantics" — `create_poll` ayrı bir RPC (`20261015120100_polls.sql:82`); `forward_message` onu çağırmıyor, satırları kendisi yazıyor. İfade "mirrors `create_poll`'s contract" olmalı.

**Düzeltme.** §8'in transport paragrafını gerçek davranışa göre yeniden yaz: hangi türler RPC ile, hangileri draft ile (D1 kararı), offline'da ne olur (R-OFF-10), fallback var mı (yoksa "yok" de), `reply_to_id` neden kopyalanmıyor (P2-7), provenance etiketi neden yok (P2-8).

### P1-3 · `ForwardMessageUseCase`'in policy overload'u ölü kod, KDoc'u yanlış

`ForwardMessageUseCase.kt:35-45`: iki overload var. `Message` alan overload policy kontrolü yapıyor; `MessageId` alan overload'un KDoc'u *"the repository will load the source if needed"* diyor — repository **kaynağı yüklemiyor**, doğrudan RPC çağırıyor (`OfflineFirstMessageRepository.kt:355-357`). Üretimde yalnızca id overload'u kullanılıyor (`ForwardViewModel.kt:154`), yani policy kontrolü **hiç çalışmıyor**; ADR'ın "`ForwardMessageUseCase` owns the policy check and both call shapes" cümlesi de geçerli değil. Policy'nin gerçekten uygulandığı yer satır görünürlüğü: `ChatViewModel.kt:911` → `MessageActionPolicy.canForward(stored)` → `MessageActionsSheet.kt:135`.

**Düzeltme.** İki seçenek: (a) tek şekil bırak — picker'dan `Message` geç (VM zaten hedef satırı tutuyor; `ForwardTargetUi` gibi kaynağı da taşıyabilir) ve id overload'unu sil; (b) `Message` overload'unu sil, use case'i tek satıra indir ve ADR'da "policy kapısı satır görünürlüğü + sunucu" diye yaz. (a) tercih: `canForward`'ın UI'dan bağımsız ikinci bir kapısı olur, "iletilemez" bir mesaj id ile iletilmeye çalışılırsa `ActionNotAllowed` döner.

### P1-4 · Arşivlenmiş sohbetlere iletilemiyor ve arama bunu "sonuç yok" diye bildiriyor

`ForwardViewModel.kt:87` `observeConversations()` çağırıyor; `ObserveConversationsUseCase.kt:16-17`'de varsayılan `list = ConversationList.Chats` → arşiv **listelenmiyor**. Arama yolu da arşivsiz (`search_my_conversations(…, p_archived = false, …)`, `supabase/README.md:198`). Sonuç: "Notes to self" gibi arşivlenmiş bir sohbete iletmek imkânsız ve kullanıcı aradığında `chat_forward_no_results` ("No chats found") görüyor — **yanlış yönlendiren** bir boş durum. VM yorumu bunu bir karar gibi yazıyor ("never the Archive (ADR 0033)") ama ADR 0033 arşivi *sohbet listesi* için tanımlar; bir **hedef seçici** için aynı kuralın geçerli olması gerekmez (WhatsApp/Telegram arşivlenmiş sohbeti hedef olarak sunar).

**Düzeltme (ürün kararı, §6-D2).** Ya (a) seçiciye arşivi dahil et (satırda "Archived" rozeti ya da ayrı bölüm; `search_my_conversations`'a `p_archived = true` ikinci sorgu ya da birleşik bayrak), ya (b) yalnızca aramada her iki listeyi tara, ya (c) bilinçli dışlama: ADR'a gerekçesiyle yaz ve boş-arama metnini "Arşivlenmiş sohbetler burada görünmez" bilgisiyle genişlet. Bugünkü hâl (sessiz dışlama + yanıltıcı boş durum) kabul edilemez.

### P1-5 · "Herkes için sil" ile iletilmiş kopyanın ilişkisi tanımsız

Zincir: `delete_message_for_everyone` path'leri döndürür ve attachment satırlarını siler (`20261011120000_message_actions.sql:635-642`) → istemci dosyaları best-effort siler (`OfflineFirstMessageRepository.kt:293-298`) → Storage DELETE policy'si **herhangi bir** attachment satırı referans veriyorsa silmeyi reddeder (`20261009120000_media_messages.sql:209-221`). P0-2(C) uygulanırsa: kaynak mesaj silindiğinde hedefteki kopya hâlâ referans verdiği için silme 403 ile reddedilir → (i) baytlar kalıcı olarak yaşar, (ii) "herkes için silinen" fotoğraf ilettiğin kişide **okunabilir kalır**, (iii) her böyle silmede `"Deleting the files of a deleted message failed"` uyarısı düşer ve `:294`'teki yorum yanlışlanır.

Bu bir hata değil, **ürün semantiği kararı** — ama bugün ne ADR'da ne README'de yazıyor. Telegram/WhatsApp bunu "forward edilen kopya bağımsızdır" diye açıkça kabul eder. **Düzeltme:** D1'de (C) seçilirse (1) ADR 0005 §8'e "iletilmiş kopya bağımsızdır; kaynağın silinmesi onu kaldırmaz" cümlesini ekle, (2) RPC'nin döndürdüğü path listesini referanssız olanlarla sınırla (P0-2(C)'deki SQL), (3) gerekirse "bu mesaj iletildi" etiketiyle kullanıcıya bağlam ver (P2-8). (A)/(B) seçilirse bu bulgu kendiliğinden kapanır.

### P1-6 · Storage read policy'si medya listelemede satır başına sequential scan üretir

`has_chat_media_reference` (migration ~satır 30-49) `(a.storage_path = p_path or a.thumbnail_path = p_path)` koşuluyla `message_attachments`'a bakıyor. `storage_path` UNIQUE kısıtının indeksiyle kapsanıyor, **`thumbnail_path` için indeks yok** (`message_attachments` üzerindeki tek indeks kısıtınki; `20261009120000_media_messages.sql:68-99`). `OR` yüzünden planner BitmapOr kuramaz → policy'nin ikinci kolu her değerlendirilişte tabloyu tarar. Storage SELECT policy'si **nesne satırı başına** çalıştığı için galeri/medya listeleme (onlarca satır) bunu onlarca kez tekrarlar; bucket büyüdükçe maliyet doğrusal artar. `PROJECT_RULES.md` §8.3: *"Frequently queried columns MUST be indexed."*

**Düzeltme.** (1) `create index message_attachments_thumbnail_path_idx on public.message_attachments (thumbnail_path) where thumbnail_path is not null;` (2) fonksiyonu tek `OR`'lu EXISTS yerine iki EXISTS'e ayır (her biri kendi indeksini kullanır):
```sql
return exists (select 1 from public.message_attachments a join public.messages m on m.id = a.message_id
               where a.storage_path = p_path and public.is_conversation_participant(m.conversation_id))
    or exists (select 1 from public.message_attachments a join public.messages m on m.id = a.message_id
               where a.thumbnail_path = p_path and public.is_conversation_participant(m.conversation_id));
```
(3) `stable` + `security definer` + `set search_path = ''` korunuyor ✓. (4) `explain (analyze)` ile bir Storage listeleme sorgusunda doğrula.

### P1-7 · Test boşluğu: veri katmanı ve fake remote

`OfflineFirstMessageRepositoryTest` 35 davranış testi içeriyor ve **her kardeş aksiyonu** kapsıyor: `editingUpdatesTheStoredMessage` (:593), `deletingForEveryoneLeavesAPlaceholderAndDeletesTheFiles` (:609), `deletingForMeRemovesTheMessagesFromTheDevice` (:627), `reactionsAreStored` (:643), `actionsNeedAConnection` (:661), `aRefusedEditKeepsTheStoredMessage` (:673), `voteShowsAtOnceAndGoesToTheServer` (:688). `forwardMessage` için **tek test yok**. PR checklist'i (§18) "Unit tests were added/updated; `allTests` is green" maddesini karşılıksız bırakıyor.

`FakeMessageRemoteDataSource.forwardMessage` (:181-199) da test dikişi olarak yetersiz: kaynağı bulamazsa `error("No source …")` fırlatıyor (sunucu davranışı değil), `client_id` tekrarını (idempotency) simüle etmiyor, `MC010/MC011/MC017` reddetmelerini üretemiyor; yorumları repo diline uymuyor ("// Find source; if not found, behave like server (but keep simple)").

**Düzeltme.**
1. Fake'i genişlet: tekrarlanan `client_id`'de aynı satırı döndür; `actionError` benzeri bir alanla `MessageError.ActionNotAllowed/MessageNotFound/Blocked` üretsin; silinmiş/system kaynağı reddetsin.
2. Testler: `forwardStoresTheCopyInTheTargetConversation`, `forwardNeedsAConnection` (`actionsNeedAConnection`'a ekle), `aRefusedForwardLeavesTheStoredTimelineAlone`, `retriedForwardDoesNotDuplicate` (P1-1'in kararı ne olursa olsun bu test davranışı kilitler), `forwardIntoATargetWithoutAnActivePagerIsNotLost`.
3. `ForwardMessageUseCase` için policy testi (D1/P1-3 kararına göre şekil).
4. UI tarafı iyi: `ForwardViewModelTest` 8 davranış + `ForwardTargetsTest` "beş an" mantığını kapsıyor ✓ (bkz. §5).

### P1-8 · Backend dokümanı güncellenmedi

`supabase/README.md` backend'in sözleşme dokümanı ve üç yer eksik:
- **§4 RPC tablosu** (:183-211): `forward_message(p_source_message_id, p_target_conversation_id, p_client_id)` satırı yok (karşılaştırma: `send_message` satırı :199 idempotency'yi ve klasör doğrulamasını anlatıyor).
- **§4 `message_attachments` satırı** (:175): "One row per file of a message" — D1'de (C) seçilirse bu cümle değişmek zorunda; (A)/(B) seçilirse değişmez ama iletimin dosya üretmediği/ürettiği netleşmeli.
- **§5 push diyagramı** (:265): `send_message / send_friend_request / add_group_members / mark_conversation_read` listesi — iletim de `messages` satırı yazdığı için zincire giriyor; `forward_message` eklenmeli (yoksa "iletimde push gitmez" sanılır; gerçekte gider ✓).

Ayrıca `PROJECT_RULES.md` §8.3'te RPC'leri sayan cümle ve ADR 0005 §8 (P1-2) aynı güncellemeyi bekliyor. §18 checklist'inin "ADR / README / CHANGELOG updated if needed" maddesi bu.

---

## 4. P2 — Kalite, tutarlılık ve UX cilası

| # | Bulgu | Kanıt | Öneri |
| --- | --- | --- | --- |
| P2-1 | Optimistic write repo desenlerinden sapıyor: `try/catch (Exception)` + aynı yazımın iki kez (`pager.insert` ve fallback `messages.upsert`) + `transactions.write` yok + cihazın hiç sayfalama yapmadığı bir sohbetin timeline'ına tek satır yazılıyor | `OfflineFirstMessageRepository.kt:361-377`; karşılaştırma `storeIfPresent` :437-446 ("storing it could create a gap in the stored timeline") ve `transactions.write` kullanımları :305, :316, :352, :443, :459 | `stores.value[storeKey(userId, target)]?.let { store -> transactions.write { store.pager.insert(listOf(forwarded.toEntity())) } }` — catch-all yok, ikinci yazım yok; hedef pager'ı aktif değilse hiçbir şey yazma (satır, sohbet açıldığında ilk sayfayla ve realtime sinyaliyle zaten gelir) |
| P2-2 | Migration dili ve yapısı repo sesine uymuyor: taslak yorumlar ("Copy attachments with same storage_path (reuse, no new Storage object)", "Copy polls (if any) – votes are NOT copied", en-dash), `select *` + satır satır poll option loop'u, boş "3. Privileges" başlığı | :180, :190-199, :207-210; karşılaştırma `create_poll`'un tek `insert … select`'i (`20261015120100_polls.sql:79-81`) | Yorumları R-LANG-7/§8.3 diline çek; poll kopyasını iki `insert … select`'e indir (`v_poll`/`v_option` record değişkenlerini kaldır); bölümleri 1 Storage policy → 2 RPC → 3 Privileges → 4 reload olarak sırala |
| P2-3 | `MessageActionsSheet` KDoc'u Forward'ı saymıyor | `MessageActionsSheet.kt:79-80` ("reactions on top, then Reply, Copy, Edit, Open in full screen and Delete") vs satır :135'teki Forward row | KDoc'u "… then Reply, Forward, Copy, Star, Edit, Open in full screen and Delete" yap (kod sırası zaten ADR ile uyumlu ✓) |
| P2-4 | Başarı toast'ı eylemsiz: "Forwarded to X" sonrası kullanıcı hedefe gidemiyor | `MetoToaster.kt:18` `show(message, kind)` — **aksiyon parametresi yok**; `MetoToastState.show` (:126-129) aksiyon kabul ediyor ama sheet kapandığı için kendi host'undaki toast kaybolur | İstenirse `MetoToaster`'a opsiyonel `MetoToastAction` ekle ve "Open" → `showConversation(targetId)`; `ForwardEffect.Forwarded`'a `conversationId` taşı (bugün yalnızca `targetTitle`). İstenmiyorsa ADR'a "bilinçli olarak eylemsiz" notu düş (ADR 0033'ün "a way back" emsali tersini söylüyor) |
| P2-5 | İlk sayfa sheet'ten kısaysa "daha fazla" hiç tetiklenmiyor | `ForwardScreen.kt:212-216` yalnızca kaydırmada çalışan `LoadMoreNearEnd`; emsal: `GroupFriendPicker.kt:44` "prefetches automatically when the visible list has fewer than `LOAD_MORE_THRESHOLD` items" | Aynı eşiği seçiciye taşı: liste kısa ve `canLoadMore` ise bir kez otomatik yükle (R-PAGE-6'ya saygılı: başarısızlıkta otomatik yükleme durur) |
| P2-6 | Uçuş sırasındaki iletimde sheet kaydırılıp kapatılırsa yazım sunucuda commit olmuş olabilir ama onay kaybolur; başarıda `forwarding` sıfırlanmadığı için entry pop edilmezse satır sonsuza dek spinner'da kalır ve tüm dokunuşlar ölür | `ForwardViewModel.kt:150-166` (`is AppResult.Success -> _effects.send(…)`; sıfırlama yok), `ForwardScreen.kt:122-125` (`onClose()`), `ChatEntryProviderInstaller.kt:89-91` | `isForwarding` iken sheet'in swipe/geri ile kapanmasını engelle (veya yazımı `applicationScope`'ta bitir — silme temizliği bunu zaten yapıyor, `:295`); başarı yolunda da `finally` ile sıfırla ya da "kapanıyor" durumunu state'e taşı |
| P2-7 | `reply_to_id` bilinçli olarak kopyalanmıyor ama hiçbir yerde yazmıyor: iletilen bir yanıt, alıntısını sessizce kaybeder | migration :176-178 (insert listesinde `reply_to_id` yok); `messages.reply_to_id` `20261011120000_message_actions.sql:32` | ADR'a bir cümle: alıntı hedef sohbette okunamayabileceği için taşınmaz (isterseniz ileride alıntı metnini gövdeye düz metin olarak gömme seçeneği) |
| P2-8 | Provenance yok: iletilmiş mesaj orijinalinden ayırt edilemiyor ("Forwarded" etiketi / `forwarded_from` kolonu yok) | `messages` kolon seti: id, conversation_id, sender_id, client_id, body, created_at, kind, latitude, longitude, location_label, reply_to_id, edited_at, deleted_at, updated_at | Ürün kararı (§6-D3): ya "etiket yok, içerik kopyası" kararını ADR'a yaz, ya nullable `forwarded_from_message_id` + balonda "Forwarded" rozeti ekle (yeni migration + `MessageDto`/domain/UI + `message_details`) |
| P2-9 | Sunucu, istemcinin "unsupported" saydığı türleri iletir (politika birebir değil); KDoc "the server validates … `canForward` semantics" diyor | `MessageActionPolicy.canForward = message.isActive` (:45), migration yalnızca `kind = 'system'` ve `deleted_at` reddediyor; `MessageRepository.kt:82-85` | KDoc'u "the server refuses a deleted source and a system event; 'unsupported' is a client-side rendering state the server cannot know" diye düzelt — davranış doğru, doküman aşırı iddialı |
| P2-10 | SQL için otomatik doğrulama yok: `supabase/tests/` dizini bulunmuyor, `supabase/README.md` yalnızca `db push` anlatıyor | `ls supabase` → `README.md config.toml functions migrations templates` | P0-1/P0-2 tam olarak bu boşluğun ürünü. Küçük bir pgTAP (`supabase test db`) paketi ekle: happy path (text/photo/poll), `MC007/MC008/MC010/MC011/MC017`, aynı `client_id` ile tekrar, hedefte attachment/poll satır sayısı. En azından §7'deki doğrulama script'ini README'ye koy |
| P2-11 | `@Serializable` özel `Environment` taşıyıcısında gereksiz (UI state değil, serileşmiyor) | `ForwardViewModel.kt:194-199`; konvansiyon UI modelleri için (`ForwardContract.kt:31-32, 60-61`) | Not: `@Immutable` gerekmez (private), `@Serializable` kaldırılabilir — kozmetik |

---

## 5. Doğru yapılmış olanlar (dokunmayın)

Bunlar doğrulandı; "kusursuzlaştırma" adına bozulmamalı:

- **Yan etkiler bedavaya geliyor.** `forward_message` yalnızca `messages` (+attachment/poll) yazdığı için `messages_after_insert → handle_message_inserted` (`20261008200000_messaging.sql:112-136`) `conversations.last_message_at`'i yükseltiyor, `messages_changed` yayını ve `signal_conversation_participants` ile realtime'i tetikliyor; `messages_after_insert_notify → handle_message_notification` (`20261016120000_notifications.sql:681-683`) push'u üretiyor; `send-push` Edge Function'ı `kind`/`body`/`location_label`/attachment okuduğu (`supabase/functions/_shared/content.ts:106-147`) için önizleme doğru. Sohbet listesi, okunmamış sayacı (`last_read_at` cursor) ve diğer cihazlara yayılım (`get_message_changes`) ek kodsuz çalışır.
- **Kolon kapsamı tam.** `messages`'ın içerik taşıyan tüm kolonları kopyalanıyor (kind, body, latitude, longitude, location_label); `edited_at`/`deleted_at` doğru olarak kopyalanmıyor; `created_at` default. `messages_body_by_kind` (`20261011120000_message_actions.sql:54-60`) aynı tür + aynı gövde ile kendiliğinden sağlanıyor. `messages_reject_system_event_reply` (`20261015120800:783-785`) `reply_to_id null` olduğu için tetiklenmiyor; `kind = 'system'` reddi doğru.
- **Poll kopyası `create_poll` sözleşmesiyle birebir:** soru `body`'de, `message_polls(message_id, multiple)`, `message_poll_options(message_id, position, text)`, oylar taşınmıyor (`20261015120100_polls.sql:15-33, 71-81`).
- **Storage policy genişletmesi minimal ve doğru:** orijinal ad/clause korunmuş ("Participants can read chat media", `20261009120000_media_messages.sql:189-195`), yalnızca `OR has_chat_media_reference(name)` eklenmiş; yardımcı fonksiyon `security definer` + `stable` + `search_path = ''` + yalnızca `authenticated`'a grant'lı. DELETE policy'si zaten referanslı nesneleri koruyor.
- **RPC istemci katmanı `sendMessage` ile simetrik:** aynı `singleRow(response, "forward_message")` yardımcı (`SupabaseMessageRemoteDataSource.kt:181-193` vs `:69-88`) → `setof` dönüşü doğru çözülüyor.
- **UI sözleşmesi ve MVI:** `@Immutable @Serializable`, `ImmutableList`, türetilmiş `isForwarding`, tek `stateIn`, `LoadMoreNearEnd` + `LoadMoreFooter`, `ObserveAsEvents`, app-wide `LocalMetoToaster` başarı / sheet-içi hata ayrımı (modal sheet kendi host'unu örttüğü için) — hepsi repo desenleriyle uyumlu ve ADR'da gerekçeli.
- **Arama semantiği R-PAGE-8'e tam uyuyor:** `displayedForwardTargets`'ın "beş anı" (termsiz stored / sunucu cevabı / cevap bekleniyor / online boş / offline cihaz eşleşmesi) `ForwardTargets.kt:58-104`'de doğru sırayla; `freshenedWith` sunucu snapshot'ını stored kopyayla tazeliyor; `isServerAnswering` "more"/retry yönlendirmesini doğru yapıyor; bağlantı **akış** olarak `combine` ediliyor (alan değil) → ilk karelerde yanlış offline banner'ı yok, alan yalnızca imperatif `isSearchAnswering()` için.
- **Navigasyon ve kaynaklar:** `ForwardMessageRoute` `@Serializable NavKey` + `SerializersModule` kaydı + yalnızca id taşıyor; `entry<ForwardMessageRoute>(metadata = SceneMetadata.bottomSheet())` ve başarıda `onClose = goBack`; `MetoIcons.Forward` → `ic_forward.xml` mevcut; 10 string tanımlı; 4 `@Preview` (light/dark/empty/loading) var; çift dokunuş koruması (`forwarding.value != null`) çalışıyor.
- **Policy testleri:** `MessageActionPolicyTest:92-97` `canForward`'ı text/location/deleted/unsupported için kilitliyor.

---

## 6. Karar verilmesi gereken ürün/mimari sorular

**D1 — Transport (P0-2'yi kapatan karar).**

| | (A) İstemci draft yolu (migration yok) | (B) Karma: RPC dosyasız türler + draft medya | (C) Tam dedup: RPC + şema gevşetme |
| --- | --- | --- | --- |
| Şema riski | Yok (migration silinir) | Yok (attachment kopyası silinir) | Yüksek: UNIQUE düşer, silme semantiği değişir, §8.3/README/ADR 0003 güncellenir |
| Offline | Evet (outbox, R-OFF-5) | Kısmi (medya evet, dosyasız türler online-only) | Hayır (R-OFF-10) |
| İdempotent retry | Bedava (outbox `client_id`) | Kısmen | Ek iş gerekir (P1-1) |
| Bayt/bant genişliği | Her iletmede yeniden yükleme | Yalnızca medyada | Tek kopya (ADR 0014 kazancı) |
| "Herkes için sil" | Değişmez | Değişmez | Değişir → ürün onayı (P1-5) |
| İş miktarı | Tür→draft eşlemesi + testler | (A) + RPC sadeleştirme | (A)'dan fazla: migration + policy + indeks + doküman + SQL testleri |

**Önerim: (B).** P0 değerini (metin/konum/anket/bundled sticker iletimi) tek round-trip ve tam sadakatle hemen verir; medyalı türler şemayı hiç zorlamadan mevcut, test edilmiş gönderim hattından (upload + outbox + push) gider; (C) ise "tek kopya" isteği gerçekten ölçülürse ayrı, kendi başına incelenen bir migration olarak yapılır. (A) da savunulabilir ve en az kodla en tutarlı davranışı verir; (B)'ye göre tek kaybı dosyasız türlerde gereksiz bir RPC turudur.

**D2 — Arşivlenmiş sohbetler hedef olabilir mi?** (P1-4) Öneri: evet, satırda "Archived" rozetiyle; değilse arama metnini dürüstleştir.

**D3 — İletilen mesajda provenance etiketi ("Forwarded") olacak mı?** (P2-8) Öneri: v1'de hayır (içerik kopyası, WhatsApp'ın ilk sürümleri gibi), karar ADR'a yazılır; etiket istenirse `forwarded_from_message_id` + rozet ayrı bir iş.

**D4 — Başarı toast'ında "Open" aksiyonu?** (P2-4) Öneri: evet — `MetoToaster`'a opsiyonel aksiyon eklemek küçük, ADR 0033'ün "geri dönüş yolu" emsaline uyuyor ve "ilettim ama nerede?" sürtünmesini bitiriyor.

**D5 — İletmeden önce açıklama/alıntı ekleme (caption) ve çoklu seçim?** Bugün kapsam dışı (tek dokunuş = gönderim, alt başlık bunu söylüyor ✓). Öneri: v1'de kapsam dışı kalsın, ADR'a "bilinçli erteleme" olarak yazılsın; çoklu seçim P2 backlog.

---

## 7. Önerilen uygulama sırası

1. **D1 kararını ver** (sahip/ürün). Karar (A) veya (B) ise: migration'ı ya sil ya da attachment kopyasını çıkar; (C) ise P0-2(C) SQL'ini + P1-5 düzeltmelerini aynı migration'a koy.
2. **P0-1:** blok kontrolü bölümünü sil (trigger'a güven), ADR cümlesini düzelt.
3. **P0-3:** kuyruğu repo kalıbına sok + `notify pgrst, 'reload schema';`.
4. **P1-6:** `thumbnail_path` indeksi + iki EXISTS'li `has_chat_media_reference`.
5. **P1-1:** retry kimliği kararını uygula (outbox işi ya da draft yolu ya da belgelenmiş "at-most-once").
6. **P1-3 + P2-1:** use case'i tek şekle indir, optimistic write'ı `transactions.write` + aktif-pager desenine çek.
7. **P1-7:** fake'i genişlet, 5 veri katmanı testini ekle, `allTests`'i çalıştır.
8. **P1-2 + P1-8 + P2-2/3/7/8/9:** ADR 0005 §8, `supabase/README.md` §4/§5, migration yorumları, KDoc'lar.
9. **P1-4 + P2-4/5/6:** ürün kararlarına göre seçici/toast/prefetch/dismiss cilası (+ `ForwardViewModelTest`'e yeni durumlar).
10. **P2-10:** SQL smoke/pgTAP paketi (bir daha P0-1/P0-2 türü hatanın statik incelemeye kalmaması için).

---

## 8. Doğrulama planı (bu sandbox'ta yapılamadı)

**Derleme/test (JVM gerekiyor):**
```bash
./gradlew :core:domain:allTests :core:data:allTests :feature:chat:impl:allTests
./gradlew :feature:chat:impl:compileKotlinIosSimulatorArm64
./gradlew spotlessCheck detekt assemble
```

**Backend (bağlı bir Supabase projesi gerekiyor):**
```bash
supabase migration list && supabase db push --dry-run && supabase db push
```
SQL editöründe hızlı duman testi:
```sql
-- P0-1: migration'ın okuduğu kolon gerçekten var mı? (bugün: yok)
select column_name from information_schema.columns
 where table_schema = 'public' and table_name = 'user_blocks';

-- P0-2: kopyayı engelleyen kısıt yerinde mi? (bugün: yerinde)
select conname from pg_constraint
 where conrelid = 'public.message_attachments'::regclass and contype = 'u';

-- P0-3: fonksiyonlar PostgREST'ten görünür mü? (null argüman → MC008 beklenir)
select public.forward_message(null, null, null);
```

**Elle kabul matrisi (iki cihaz, iki hesap):**

| # | Senaryo | Beklenen |
| --- | --- | --- |
| 1 | Metin ilet → direct sohbet | Hedefte aynı metin, toast "Forwarded to …", sheet kapanır, sohbet listesi öne çıkar, push gider |
| 2 | Fotoğraf/album/video/belge/sesli mesaj/çıkartma ilet | **P0-2 kararı sonrası** hedefte medya açılır; (C) ise Storage'da tek nesne |
| 3 | Konum + anket ilet | Konum etiketi/noktası aynı; anket sorusu ve seçenekleri aynı, oylar sıfır |
| 4 | Aynı satıra iki kez hızlı dokun | Tek kopya (spinner + `inFlight`) |
| 5 | Timeout sonrası tekrar dene | **P1-1 kararı sonrası** tek kopya |
| 6 | Engellenmiş kullanıcıya direct iletim | `MC017` → "blocked" metni; Logcat'te `42703` yok |
| 7 | Silinmiş (tombstone) / system event satırı | Satırda Forward yok; id ile zorlanırsa `MC010`/`MC011` |
| 8 | Offline iletim | R-OFF-10'a göre hemen "no connection" (ya da D1(A/B) seçildiyse medyada kuyruk) |
| 9 | Uzun sohbet listesi + arama | Sunucu cevabı, "more" doğru hedefe, başarısızlıkta retry; kısa ilk sayfada **P2-5** sonrası otomatik prefetch |
| 10 | Arşivlenmiş sohbeti ara | **D2 kararı sonrası** ya listede rozetle ya da dürüst boş metin |
| 11 | Kaynağı "herkes için sil" | **D1/D3 kararı sonrası** belgelenmiş davranış; uyarı log'u yok |
| 12 | Erişilebilirlik/yerelleştirme | TalkBack/VoiceOver satırı "Forward" olarak okur; tüm metinler `strings.xml`'den |

---

## 9. Sonuç

Özellik **UI/UX ve ViewModel katmanında repodaki en olgun desenleri izliyor** ve orada kalan işler cila düzeyinde (P2-4/5/6). Taşıyıcı mimari karar — "iletim normal bir `messages` satırıdır, yan etkiler trigger'lardan gelir" — doğru ve korunmalı. Ancak **SQL katmanı bugünkü hâliyle çalışmıyor**: iki kesin çalışma zamanı hatası (P0-1, P0-2) ve bir dağıtım riski (P0-3) var; P0-2 aynı zamanda dokümanlarda hiç tartışılmamış bir şema kararı (D1) gerektiriyor. Bu üçü kapanmadan migration uygulanmamalı ve PR merge edilmemeli. P1 listesi (retry kimliği, ADR/README gerçeği, ölü use case overload'u, arşiv erişimi, silme semantiği, policy performansı, veri katmanı testleri) kapanmadan da özellik "kusursuz" sayılamaz — çünkü bunların her biri ya kullanıcıya yanlış bilgi veriyor ya da gerçek kullanımda (zayıf ağ, arşiv, silme) ortaya çıkıyor.

---

## 10. Ek — uygulanan düzeltmeler (2026-10-21, bu rapor sonrası)

Kararlar: **D1 = (B) karma taşıyıcı**, **kapsam = tümü** (P0 + P1 + P2, D2/D3/D4/D5 dahil).
Aşağıdaki her satır, rapordaki bulgunun kapanışını ve kapanışı taşıyan dosyayı gösteriyor.

| Bulgu | Kapanış | Dosya |
| --- | --- | --- |
| **P0-1** blok kolonu | `user_blocks.blocked_at` okuması ve RPC'deki blok kolu **silindi**; engeli kurallara uygun yer (`refuse_blocked_direct_message` trigger'ı → `MC017`) kuruyor. | `supabase/migrations/20261029120000_forward_message.sql` |
| **P0-2** `unique(storage_path)` | D1=B ile ortadan kalktı: dosya taşıyan bir iletim artık bu RPC'ye hiç gelmiyor. RPC ek olarak attachment'ı olan kaynağı `MC010` ile reddediyor (savunma derinliği); şema kısıtı **korundu**. | aynı migration + `core/domain/.../message/ForwardDrafts.kt` |
| **P0-3** şema cache + bölüm düzeni | `notify pgrst, 'reload schema';` eklendi; dosya tek bir amaca (RPC) indirildi, grant/revoke/notify kuyruğu konvansiyona uygun. Storage-policy bölümü ve `has_chat_media_reference` **kaldırıldı** (D1=B onları gerektirmiyor). | aynı migration |
| **P1-1** retry çift mesaj | İletim başına **tek `client_id`**: başarısız denemenin id'si `pendingForward`'da tutuluyor, retry aynı id'yi soruyor (sunucu ilk denemenin kopyasını dönüyor); kullanıcı tekrar iletirse yeni id ⇒ iki kopya. İkisi de testle kilitlendi. | `core/data/.../message/OfflineFirstMessageRepository.kt` |
| **P1-2** ADR/README gerçeği | ADR 0005 §8 taşıyıcı kararı baştan yazıldı (iki yol, üç seçenek neden reddedildi, offline farkı, provenance yok), UI/UX maddeleri ve layering paragrafı gerçek akışa çekildi; `supabase/README.md`'ye RPC satırı ve push diyagramı girdisi eklendi. | `docs/adr/0005-message-actions.md`, `supabase/README.md` |
| **P1-3** ölü overload | İd-temelli overload **silindi**; tek giriş noktası `(sourceMessageId, targetConversationId)`. Kaynağı cihazdan okuyan `storedMessage` + policy kontrolü artık production'ın geçtiği yolda. | `core/domain/.../usecase/ForwardMessageUseCase.kt`, `MessageRepository.kt` |
| **P1-4** arşiv erişimi (D2) | Terim iki listeyi de soruyor (`Chats` + `Archive`, iki `ConversationSearchController`); sohbet eşleşmeleri önce, arşivdekiler sonra ve ikinci satırında "Archived" ile; `canLoadMore` ikisinin OR'ı; yalnızca sohbetlerin hatası toast'lanıyor, retry ayağı ikisinden birinin hatasını taşıyor. | `ui/forward/{ForwardViewModel,ForwardTargets,ForwardContract,ForwardScreen}.kt`, `strings.xml` |
| **P1-5** silme semantiği | Belgeye yazıldı: kopya bağımsız bir satır ve kendi dosyaları vardır; kaynağı "herkes için sil" yalnızca kaynağın satırını ve dosyalarını götürür (ADR 0005 §8). RPC ayrıca tombstone'ı `MC010` ile reddediyor. | `docs/adr/0005-message-actions.md` |
| **P1-6** policy sequential scan | D1=B ile fonksiyon ve policy genişletmesi tamamen kaldırıldı ⇒ bulgu **geçersiz** (performans riski de ortadan kalktı). | migration |
| **P1-7** test boşluğu | `forward_message` artık fake remote'da gerçek RPC'nin kurallarıyla taklit ediliyor (idempotency, `MC010`/`MC011` biçiminde ret, attachment kopyalamama) ve veri katmanında **5** yeni test var (izlenen hedefe yazma, izlenmeyen hedefte tek satır bırakmama, retry'da aynı id, iki kez iletmede iki kopya, ret sonrası depoyu bozmama). | `core/data/src/commonTest/.../{FakeMessageRemoteDataSource,OfflineFirstMessageRepositoryTest}.kt` |
| **P1-8** backend dokümanı | `supabase/README.md` §2 tablosu ve §5 push diyagramı güncellendi; `PGRST202` bölümü (§7) artık bu RPC'yi de kapsıyor. | `supabase/README.md` |
| **P2-1** tek soru tek cevap | `archivedSearch` `onFailure` almıyor (varsayılan): bir terim için iki hata toast'ı yok. | `ForwardViewModel.kt` |
| **P2-2** connectivity alanı | Bağlılık state'e **flow** olarak giriyor; `isOnline` alanı yalnızca emperatif yönlendirmede (load-more/retry hedefi) okunuyor ⇒ ilk karelerde "offline" parlaması yok. | `ForwardViewModel.kt` |
| **P2-3** toast aksiyonu (D4) | `MetoToaster`'a `show(message, kind, action)` overload'u (R-COMP-43), `App.kt`'de uygulama geneli toaster artık aksiyonu `MetoToast`'a taşıyor, sheet kapanışında **"Open"** aksiyonlu onay gösteriliyor ve `ChatEntryProviderInstaller` `onOpenConversation = showConversation` veriyor. | `MetoToaster.kt`, `App.kt`, `ForwardScreen.kt`, `ChatEntryProviderInstaller.kt` |
| **P2-4** satır serbest bırakma | `forwarding` başarıda **ve** başarısızlıkta temizleniyor; test başarı sonrası `assertNull(forwardingTargetId)` diyor. | `ForwardViewModel.kt`, `ForwardViewModelTest.kt` |
| **P2-5** prefetch | Kısa ilk sayfada da sonraki sayfa isteniyor (`GroupFriendPickerEffects` deseni: eşik altında satır + `canLoadMore` + `Idle`). | `ForwardScreen.kt` |
| **P2-6** spinner ömrü | (P2-4 ile aynı kapanış.) | — |
| **D3** provenance | v1'de "Forwarded" etiketi ve kolonu **yok**: bilinçli karar olarak ADR 0005 §8'e yazıldı (kopya, iletenin gönderdiği bir mesajdır). | `docs/adr/0005-message-actions.md` |
| **D5** kapsam dışı bırakılanlar | İletmeden önce başlık/caption düzenleme ve çoklu seçim bilinçli erteleme olarak ADR'ye ve buraya not düşüldü; ikisi de mevcut akışı değiştirmiyor. | `docs/adr/0005-message-actions.md` |

**Yeni/eklenen testler:** `OfflineFirstMessageRepositoryTest` (40 `@Test`), `ForwardViewModelTest` (13: arşiv eşleşmesi + rozet, dosyalı mesajın kendi kopyası olarak gitmesi, okunamayan dosyanın "hiçbir şey göndermeden" başarısız olması, cihazda olmayan mesajın `MessageNotFound`'u, iletilemeyen mesajın sunucuya sorulmadan reddi), `ForwardTargetsTest` (13: iki listenin sırası, tek arşiv eşleşmesinin "boş sonuç" sayılmaması, iki liste de cevap vermeden "sunucu cevapladı" denmemesi).

**Bu sandbox'ta doğrulanamayanlar:** JVM/Gradle ve bağlı Supabase projesi yok ⇒ `./gradlew compileKotlinJvm allTests` ve `supabase db push` **çalıştırılmadı**. Değişen dosyalarda statik kontrol yapıldı (import sırası, parantez/süslü parantez dengesi, silinen API'lerin kalan çağrıları, `MessageRepository` taklitlerinin yeni üyeleri). Doğrulama §8'deki komutlarla yapılmalı; elle kabul matrisindeki 2., 5., 8., 10. ve 11. satırlar bu değişiklikle birlikte **yeni beklenen** davranışı yazıyor.
