# MetoChat — dosya bazlı ve çok disiplinli profesyonel denetim

**Denetim tarihi:** 30 Ekim 2026 (UTC)<br>
**Kaynak:** `Meteh4/MetoChat`, `arena/d7b6ed64-metochat` dalı, başlangıç HEAD `f2a155d1e11373f23e76484485b86af29f6bb75b`.<br>
**Dosya eki:** [MetoChat_Dosya_Eki_2026-10-30.csv](MetoChat_Dosya_Eki_2026-10-30.csv). Proje kökündeki bu CSV, incelenen HEAD’deki **1.900 dosyanın her biri** için ayrı yol, SHA-256, boyut, içerik gözlemi, ekip rolü ve varsa bulgu kodu içerir.

> **Yayın kararı önerisi: NO-GO.** Güçlü bir çok platformlu mimari ve kapsamlı özellikler vardır; buna rağmen yerel olarak **çalıştırılarak doğrulanan APNs imzalama kusuru** ve kanıtlanmamış yayın kontrolleri, profesyonel bir ekipte kamuya açık yayını durdurur. Gerçek APNs, canlı Supabase, uygulama derlemeleri ve cihaz testi bu ortamda yapılmadı. Üretim ortamında aynı arızanın gözlendiği iddia edilmez.

## 1. Kapsam, yöntem ve kanıt düzeyi

- **Dosya kapsamı:** `git ls-files` ile başlangıç HEAD’inden alınan **1.900 izlenen dosya**, toplam **10.314.093 bayt**. Başlıca türler: 1.448 Kotlin, 152 XML, 102 Markdown, 69 SQL, 31 Gradle Kotlin. Bütün dosyaların baytları tek tek okundu; metinlerde yapı ve semboller, ikili dosyalarda imza/boyut/SHA-256 kaydedildi. XML/Plist, JSON ve TOML ayrıştırıldı; kritik kod, migration ve karar belgeleri ayrıca elle incelendi. Temsili Android/iOS ikonları görsel karşılaştırıldı.
- **Dürüst sınır:** Bu kapsam, her dosyanın her satırının insan tarafından elle denetlendiği, tüm kod yollarının çalıştırıldığı veya güvenlik onayı verildiği anlamına **gelmez**. CSV’deki boş bulgu kodu “risksiz/onaylı” demek değildir. Git’te izlenmeyen dosyalar, mağaza konsolları, gerçek servis ayarları ve kullanıcı verisi incelenmedi. Rapor ve CSV başlangıçtaki 1.900 dosya sayımına dahil değildir.
- **Kanıt etiketleri:** **Ç** = izole çalıştırma/reprodüksiyon; **K** = kaynak kodda doğrudan görülen koşul; **R** = kaynakta işaret edilen, canlı etkisi/istismarı sınanmamış risk; **S** = süreç/doküman/depo kanıtı; **G** = görsel kaynak incelemesi. Sonuçlar **1×P0, 12×P1, 6×P2, 2×P3** = 21 bulgudur. P0 doğrudan yayın engeli, P1 yayın öncesi çözüm veya yazılı risk kabulü, P2 planlı düzeltme, P3 kalite borcudur.

### Gerçekten çalıştırılan kontroller

| Kontrol | Gözlenen sonuç | Sınır |
|---|---|---|
| Yerel üretilmiş P-256 anahtarıyla Deno WebCrypto, `signJwt(ES256)` ve sahte `fetch` ile `sendToDevice()` | ES256 WebCrypto imzası 64 bayt ham veriydi; `Unexpected ECDSA signature: no SEQUENCE`. `sendToDevice()` sonucu `failed`, HTTP çağrısı **0**. Aynı ortamda RS256 imzası çalıştı. | Apple servisine bağlanılmadı; canlı Edge ortamı test edilmedi. |
| `npx deno@2.9.6 check` dört hedefe | `send-push` yolunda `_shared/jwt.ts:34-36` **TS2769**; `unfurl-link`, `export-user-data`, `_shared/zip` kontrolleri geçti. | Canlı ortamın Deno sürümü bilinmiyor. |
| Deno `unfurl-link/index_test.ts` ve `_shared/zip_test.ts` | **10/10** geçti (8+2). | Gerçek ağ SSRF testi veya worker’ın içindeki ayrı ZIP kopyasının testi değil. |
| `tools/group-e2ee-tests`: `npm ci` + `npm test` | **3 izole PGlite testi** geçti. | Tam Supabase şeması/RLS ya da cihazlar arası test değil. |
| `scripts/verify-rich-push.sh`, `scripts/verify-widgets.sh` | **92/92** ve **147/147** statik kontrol geçti. | Gerçek push/widget ekranı veya OS davranışı değil. |
| `tools/design-system-reuse-check.py` | Geçti; **28 bilinen borç dosyası** kaydediliyor. | Erişilebilirlik/kontrast onayı değil. |
| `scripts/verify-chat-encryption-ui.sh` | **2/3** geçti; eski `ChatScreen` regex beklentisi 1 kontrolü kırıyor. | Tek başına ürün kusuru kanıtı değil. |
| Kaynak envanteri | **202 test dosyası**, kaynakta **1.282 `@Test`** işareti; izlenen XML/JSON/TOML ayrıştırılabildi. | Testlerin koştuğunu veya kapsama yüzdesini kanıtlamaz. |
| `supabase/functions/_shared/content_test.ts` | **Çalıştırılamadı**: `jsr:@std/assert@1.0.6` manifesti ortamdan yüklenemedi. | Başarısız test sayılmaz. |
| Android/iOS/desktop derleme, gerçek DB migration ve cihaz | **Yapılamadı:** JDK/Gradle, Xcode, Supabase CLI, Docker/psql ve cihaz yok. | Derlenebilirlik veya mağaza uygunluğu hükmü verilmez. |

> 30.10.2026’dan ileri tarihli SQL migration dosyaları vardır; dosya adındaki tarih dağıtımı otomatik ertelemez. Bunların gerçek servislerde uygulanıp uygulanmadığı bilinmiyor. Denetimde gizli anahtar veya kullanıcı verisi kullanılmadı.

## 2. Yönetim için bulgu haritası

| Kod | Öncelik / kanıt | Karar konusu | Sahip |
|---|---|---|---|
| **F01** | **P0 · Ç** | ES256 JWT hatası nedeniyle APNs isteği çıkmıyor. | Backend/Edge + iOS |
| **F02** | P1 · Ç | Push fonksiyonunun Deno tip kontrolü TS2769 veriyor. | Backend/CI |
| **F03** | P1 · K/R | 90 gün sonra silinen “benim için sil” işareti mesajı geri gösterebilir. | DB + Ürün + KVKK |
| **F04** | P1 · S | Yazılı CI/lint/kapsama/build kapıları depoda bağlı değil. | DevOps + Teknik lider |
| **F05** | P1 · K | Room sürüm 21’in JSON şemaları Git’te yok. | KMP DB + QA |
| **F06** | P1 · K/R | Sürüm düşürmede yıkıcı Room fallback veri/anahtar kaybı doğurabilir. | KMP DB + Release |
| **F07** | P1 · K/R | E2EE ilk temas anahtarı TOFU; mutlak sunucu-ikamesi vaadi geçersiz. | AppSec + Ürün |
| **F08** | P1 · K/R | DSAR worker bellekte ZIP’liyor; 100 MiB export sınırı var. | Backend + Gizlilik |
| **F09** | P1 · R | Link unfurl’de DNS kontrolü bağlantının IP’sine sabitlenmiyor. | Backend + AppSec |
| **F10** | P2 · K | Cihaz tokeni/FCM kimliği ham log’a yazılabiliyor. | Backend + SRE |
| **F11** | P2 · K | Ana ürün dizgileri İngilizce, Türkçe kapsam çok sınırlı. | Ürün + Yerelleştirme |
| **F12** | P1 · K | Android release R8 kapalı; iOS APNs development, yayın ayarları manuel. | Release + Mobil |
| **F13** | P2 · K/R | Room’da şifresiz özel E2EE anahtarı; secure session manager iddiası teyitsiz. | AppSec + Mobil |
| **F14** | P1 · K/R | Grup E2EE varsayılan kapalı; rollback yeni mesajları plaintext’e döndürür. | Ürün + AppSec |
| **F15** | P2 · K/S | ADR/README güncel rollout’a uymuyor; kırık review bağlantısı var. | Mimari + Teknik yazım |
| **F16** | P1 · S | Üç QA release listesinde **141/141 kutu boş**. | QA + Release |
| **F17** | P2 · Ç | Sohbet E2EE betiğindeki 1/3 başarısızlık eskimiş regex. | QA otomatizasyon |
| **F18** | P3 · K | Tasarım sistemi kontrolünün 28 dosyalık kayıtlı Material borcu var. | UX + UI altyapı |
| **F19** | P3 · K | `.pyc` ve IDE sözlüğü gibi üretilen artefaktlar izleniyor. | Geliştirici deneyimi |
| **F20** | P1 · G/K | Android varsayılan yeşil robot simgesi, iOS özel mavi ikon. | Marka/UX + Mobil |
| **F21** | P2 · S | İzlenen depoda changelog/lisans/politika/olay-runbook artefaktı görülmedi. | Ürün + Hukuk + SRE |

## 3. Kritik ve yüksek öncelikli bulgular

### F01 · APNs ES256 JWT: yerel olarak doğrulanmış yayın engeli (P0, Ç)

**Kanıt:** `supabase/functions/_shared/jwt.ts:44-48,56-74` ECDSA P-256 `crypto.subtle.sign` çıktısını DER `SEQUENCE` sanıp `derToRawSignature` çağırıyor. Yerel Deno 2.9.6 denemesinde WebCrypto sonucu JWS’nin istediği **64 bayt ham `r||s`** imzaydı; fonksiyon `Unexpected ECDSA signature: no SEQUENCE` hatası verdi. `_shared/apns.ts:25-36,92-105` hatayı yakalayıp `failed` döndürdü; mock `fetch` **hiç çağrılmadı**. `_shared/fcm.ts:82-95` RS256 kullanıyor ve aynı DER yolundan geçmiyor; FCM’nin canlı teslimatı doğrulanmadı.

**Koşullu etki:** Aynı WebCrypto davranışına sahip Edge ortamında APNs doğru yapılandırılsa bile istek Apple’a ulaşmaz. Gerçek Apple ağına veya canlı Supabase’e bağlanılmadı. **Kapanış ölçütü:** Ham ES256 biçimini doğru kullanın; JWT’yi public key ile doğrulayan test, sahte fetch’in tam bir kez çağrılması ve hata testi ekleyin. Sonra sandbox **ve** production APNs cihaz teslimatını, token reddi ve background/foreground olaylarını gerçek cihazda ölçün. F02’yi aynı değişiklikte düzeltin.

### F02 · Deno tip kontrolü ayrıca kırık (P1, Ç)

`npx --yes deno@2.9.6 check supabase/functions/send-push/index.ts` komutu `_shared/jwt.ts:34-36` üzerinde `Uint8Array<ArrayBufferLike>` → `BufferSource` uyumsuzluğu (**TS2769**) veriyor; diğer üç Edge/ZIP hedefi geçti. Bu, F01’deki **ayrı çalışma zamanı** arızasından bağımsızdır: `--no-check` ile imzalama yine hata verdi. `ArrayBuffer` sınırını güvenli kopyalayın, Deno sürümünü sabitleyin, `deno check` + testleri PR kapısına bağlayın.

### F03 · “Benim için sil” ve 90 günlük saklama birbiriyle çelişiyor (P1, K/R)

`supabase/migrations/20261108120000_retention_job.sql:149-155` içindeki `retention_run()` varsayılan 90 gün sonunda `message_hidden` işaretlerini siliyor; SQL yorumu **yeniden görünme ihtimalini açıkça kabul ediyor**. `20261011120000_message_actions.sql:425-432` sorgusu mesajı bu işarete göre saklıyor; UI `feature/chat/impl/src/commonMain/composeResources/values/strings.xml:143` “Delete for me only removes it here” diyor. İlgili migration/job çalışmışsa, hâlâ sunucuda bulunan aktif mesaj yeni cihaz, sayfalama veya yeniden yüklemede bu kullanıcıya geri dönebilir; zaten tombstone edilmiş/silinmiş mesajlar için iddia geçerli değil. Mevcut ekranın hemen değiştiği veya canlıda migration’ın çalıştığı iddia edilmez.

**Kapanış:** Ürün ve gizlilik ekibi “benim için sil”in kalıcı semantiğini onaylamalı; gizleme işaretini mesaj durdukça koruyun veya kullanıcıya gerçeğe uygun açık saklama politikası sunun. Gerçek PostgreSQL testinde 91 gün önce gizlenen ve karşı tarafta aktif kalan mesajın yeni/eski cihaz sorgularında görünmediğini doğrulayın.

### F04 · Standartlarda yazılı ama çalışmayan CI/yayın kapısı (P1, S)

`PROJECT_RULES.md:1043-1056` PR başına Gradle lint, test, Kover, Android/desktop paketleme ve macOS iOS build’i şart koşuyor; **aynı belge** bugün `.github/` olmadığını ve bazı görevlerin daha uygulanmadığını söylüyor. İzlenen depoda iş akışı yok. `core/network/build.gradle.kts` eksik Supabase bilgisi için boş varsayılan üretip sadece uyarı veriyor. `supabase/config.toml` içindeki üç `verify_jwt=false` **bilinçli ayar**: Edge işleyicilerinde özel secret/Bearer doğrulamaları var; burada açık erişim iddia edilmez, bu güvenlik varsayımı negatif testle korunmalı.

**Kapanış:** Gerçekten mevcut görevlerle PR CI’si; Gradle Android/desktop ve macOS iOS build, Deno check/test, izole PGlite ve gerçek PostgreSQL/Supabase CLI RLS rol matrisi, gizli bilgi taraması, release yapılandırması ve başarısızlıkta merge engeli. Spotless/Detekt/Kover görevlerini gerçekten ekledikten sonra zorunlu kılın. Depo dışında CI çalışıp çalışmadığı ayrıca teyit edilmeli.

### F05/F06 · Room geçişi ve downgrade verisi (P1, K/R)

`core/database/.../MetoDatabase.kt:45-93` sürüm **21**, `exportSchema=true`; `core/database/schemas/README.md` 1–21 JSON şemalarının henüz depoya alınmadığını söylüyor. `MetoDatabaseMigrations.kt` ve örnek migration testi **var**, fakat şema snapshot’lı doğrulama eksik (**F05**). `DatabaseFactory.kt:36` `fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)` kullanıyor (**F06**); offline outbox ve Room’daki E2EE kimliği gibi yerel verilerin silinmesi olası. Ortamda Gradle/cihaz testi yapılamadı. **Kapanış:** Eski şema JSON’larını sürümleyin, gerçek veriyle yükseltme ve rollback testleri çalıştırın; outbox/idempotency ve anahtar sürekliliğini güvenceye alın. Sessiz downgrade silmesi yerine kontrollü geri alma veya açık kullanıcı kararı uygulayın.

### F07 · İlk temas TOFU, mutlak E2EE söylemini karşılamaz (P1, K/R)

`core/data/.../e2ee/E2eeKeyManager.kt:135-158` karşı tarafın ilk public key’ini sunucu dizininden doğrulamadan sabitliyor. `docs/adr/0048-e2ee-messaging.md` ve `core/crypto/.../CryptoPlatform.kt:57-61` içindeki mutlak sunucu-ikamesi güvencesi, **ilk doğrulanmamış temas için** geçerli değildir. Bu, mevcut konuşmaların açık metin olduğu veya sunucunun saldırdığı kanıtı değildir. **Kapanış:** Güvenlik numarası/QR ile doğrulama, anahtar değişimi uyarısı, ilk temas tehdit modeli, güncel pazarlama/ADR metni, olumsuz güvenlik testleri ve bağımsız kriptografi incelemesi.

### F08 · Büyük hesap DSAR çıkışı kırılabilir (P1, K/R)

`supabase/functions/export-user-data/index.ts:738-815` verileri bellek içi JSON/ZIP olarak birleştirip yükler; `supabase/migrations/20261031120000_dsar_data_export.sql:76-86` özel export bucket’ında **100 MiB** `file_size_limit` koyar. Büyük hesapta boyut/bellek sorunu olası; canlı hesap ölçeği bilinmiyor. Geçen iki ZIP testi `_shared/zip.ts` üzerindedir; worker’daki kopya ZIP implementasyonunu test etmez. **Kapanış:** Sayfalanmış/streaming çıkış, ön kota/boyut kontrolü, büyük çıktı için çoklu arşiv/teslim planı, worker retry/SLA/TTL ve doğrudan worker paketleyicisine test.

### F09 · Link önizleme DNS ile bağlantı IP’si ayrılabiliyor (P1, R)

`supabase/functions/unfurl-link/index.ts:711-739,1492-1525,1542-1574` özel IP/redirect kontrolleri uygular; bu **olumlu savunmadır**. Ancak doğrulanan IP, `fetch` transport bağlantısına pinlenmiyor; DNS değişirse doğrulanan ve bağlanılan adres ayrılabilir. Canlı exploit gösterilmedi; geçen 8 Deno testi gerçek bağlantı-IP eşleşmesini ölçmüyor. **Kapanış:** Egress ağ politikasını daraltın; doğrulanan IP’ye bağlanabilen proxy/transport ve Host/TLS SNI koruması ile DNS değişimi ve redirect regresyonlarını test edin; SSRF pen-test yaptırın.

### F12/F16/F20 · Mağaza paketi ve cihaz imzası eksik (P1, K/S/G)

- **F12:** `androidApp/build.gradle.kts:41-52` release `versionCode=1`, `versionName=1.0`, `isMinifyEnabled=false`; `PROJECT_RULES.md:975,1084` ise R8 açık diyor. `iosApp/Configuration/MetoChat.entitlements:13-14` `aps-environment=development`; `Config.xcconfig:7-8,34-38` prod eşleştirmesini elle tarif ediyor. `iosApp/iosApp.xcodeproj/project.pbxproj` iOS **18.2** alt sınırını ve signing ayarlarını içeriyor. R8 açılırsa keep-rule/release smoke, iOS’ta sandbox/prod arşiv testi ve sürüm/imza otomasyonu şart.
- **F16:** `docs/qa/home-screen-widgets-release-checklist.md` **50**, `qr-user-invites-release-checklist.md` **48**, `rich-notifications-release-checklist.md` **43** boş kutu: toplam **141 boş, 0 işaretli**. Bu “hiç test yapılmadı” anlamına gelmez; depoda sign-off yok. Android OEM/küçük ekran, gerçek iOS cihaz, desktop paket, offline/backup, bildirim ve ekran okuyucu kanıtlarını sürüm/kişi/tarih ile kaydedin.
- **F20:** `androidApp/src/main/AndroidManifest.xml:57-59` `@mipmap/ic_launcher` / round PNG’lere işaret ediyor. Görsel olarak incelenen Android ikon varyantları **yeşil ızgaralı varsayılan Android robotu**, iOS `iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/app-icon-1024.png` **mavi zeminli beyaz geometrik ikon**. Marka sahibi ortak görseli onaylasın; 10 Android yoğunluk/şekil varyantı ve mağaza/launcher görünümü doğrulansın.

### F14 · Grup E2EE’yi varsayılan özellik diye pazarlamayın (P1, K/R)

`supabase/migrations/20261123120000_group_e2ee_state.sql:1-3` ve `20261124120000_group_e2ee_rollout.sql:1-12,49-57` grup E2EE switch’ini varsayılan **kapalı** tutuyor. Servis rolü etkinleştiriyor; `false` rollback geçmiş ciphertext’i açmaz ama **sonraki mesajları plaintext’e** döndürebilir. İstemci `GroupEncryptionGate.kt`, grup anket şifreleme migration’ları ve izole testler mevcut; “özellik hiç uygulanmadı” demek de yanlış. ADR 0057’nin “not implemented” başlığı güncel kodla uyuşmuyor (**F15**). **Kapanış:** Grup bazlı switch/sürüm uyumluluğu, rollback uyarısı ve kilit göstergesi; gerçek Supabase/RLS ve iki-üç fiziksel cihazda gönderme/okuma/üye değişikliği testi, güvenlik ve ürün onayı.

## 4. Orta ve düşük öncelikli bulguların kapanışı

- **F10 · Log gizliliği (P2):** `_shared/apns.ts:84-90` iptal tokenini ve `_shared/fcm.ts` geçersiz kurulum kimliğini açık loglayabilir. Ham tanımlayıcı yerine maskelenmiş/salt’lı korelasyon ID’si; erişim ve saklama süresi politikası. `PROJECT_RULES.md:1084` “loglarda kişisel veri yok” kuralını doğrulayın.
- **F11 · Yerelleştirme (P2):** Ana Compose dizgileri İngilizcedir. `shared/.../values-tr/strings.xml` içinde **15**, Android `values-tr/share.xml` içinde **1** Türkçe paylaşım dizgisi var. Türkiye hedefse auth, hata, silme, güvenlik, bildirim ve mağaza metinlerinin tam TR envanteri/testi; İngilizce ürün stratejikse bilinçli ürün kararı.
- **F13 · Kabul edilmiş güvenlik ödünleşimi (P2):** `MetadataCryptoKeyStore.kt`/`E2eeKeyManager.kt` private key’i şifresiz Room metadata’da tutuyor; `backup_rules.xml` ve `data_extraction_rules.xml` Android yedeklerden DB/dosyaları dışlıyor. ADR 0048’de belgeli tasarım kararıdır, yeni sızıntı kanıtı değildir. Cihaz/yedek/restore test edin ve donanım destekli anahtar deposu gereksinimini değerlendirin. `PROJECT_RULES.md:1082` özelleştirilmiş secure `SessionManager` vaat ederken `SupabaseClientFactory.kt` yalnız `applyPlatformDefaults()` kullanıyor: bağımlılığın gerçek oturum deposu bu ortamda teyit edilmedi; “tokenlar düz metin” hükmü verilmez.
- **F15 · Doküman durumu (P2):** `docs/adr/0057-group-end-to-end-encryption.md:3-5` “Proposed; not implemented” diyor; kaynak/SQL var ancak feature flag rollout edilmemiş olabilir. `README.md:127` sohbet rotasını hâlâ “placeholder” tanımlar; `docs/adr/0043-desktop-video-transcoding.md:212` içindeki bir inceleme bağlantısı depoda çözülmüyor. “Kod var / etkin değil / cihaz onayı yok” ayrımını yazın; eski review’ları güncel release sign-off saymayın.
- **F17 · Statik test bakımı (P2):** `scripts/verify-chat-encryption-ui.sh` artık kullanılmayan `ChatScreen.kt` `search.isActive` koşulunu arıyor. **1/3 başarısızlık ürün arızası kanıtı değildir.** Testi bugünkü navigasyon akışı ve gerçek Compose UI davranışına bağlayın.
- **F18 · Tasarım borcu (P3):** `tools/design-system-reuse-check.py` **28 mevcut dosyayı** bilinen Material widget istisnası sayar; betik geçtiği için bunlar “28 yeni ihlal” değildir. Öncelikli ekranlar, kontrast, %200 metin, Reduce Motion, TalkBack ve VoiceOver için planlı borç kapatma. `docs/reviews/2026-10-30-message-motion.md` tamamlananları/kalanları ayrı listeler.
- **F19 · Depo hijyeni (P3):** İzlenen `tools/__pycache__/design-system-reuse-check.cpython-311.pyc` ve `.idea/dictionaries/*` yeniden üretilebilir; `build.gradle.kts` IDE sözlüğünü senkronizasyonda yazıyor, `.gitignore` bunu özellikle hariç tutuyor. Gerekli değilse izlemeyi bırakın; doğrudan çalışma zamanı kusuru değil.
- **F21 · Hukuk ve operasyon artefaktı (P2):** `git ls-files` kapsamındaki depoda `CHANGELOG`, `LICENSE`/`COPYING`, gizlilik politikası/koşullar veya olay müdahale runbook’u başlıklı dosya bulunmadı. `PROJECT_RULES.md:1060-1063` changelog kuralı koyar. Dışarıda yayımlanmış belgeler **olabilir**; “politika yok” denemez. Mağaza URL’leri, KVKK/GDPR veri işleme envanteri, üçüncü taraf lisansları, güvenlik iletişimi ve on-call eskalasyonunu yayın paketine bağlayın.

## 5. Profesyonel ekipte rol bazlı değerlendirme

| Rol/ekip | Olumlu gözlem | Karar ve sahiplenilecek iş |
|---|---|---|
| **Genel müdür/ürün sponsoru** | Android, iOS, desktop, offline ve zengin sohbet kapsamı güçlü. | F01 düzeltmesi ve F03/F04/F12/F16/F20 kapıları doğrulanmadan kamuya açık GO vermeyin; kalan risk kabulünü yazın. |
| **Ürün yöneticisi/PO** | Widget, bildirim, gizleme, DSAR ve E2EE yolculukları tasarlanmış. | “Benim için sil” semantiği (F03), grup rollout (F14), pazar dili (F11) ve iOS 18.2 erişim kararını imzalayın. |
| **Teknik lider/mimar** | KMP modülerlik, ADR’ler, offline-first ve domain/data/UI katmanları olumlu. | Yazılı kural ile kod/deploy farkını kapatın; `ChatViewModel.kt` gibi yoğun modülleri bölün; F04/F05/F15’i yönetin. |
| **Kotlin/Compose ekibi** | Feature UI ve design-system kaynakları mevcut. | UI state, retry, kripto göstergesi, arama navigasyonu, ekran okuyucu ve F17 regresyonlarını gerçek UI testleriyle doğrulayın. |
| **Android sorumlusu** | Backup dışlamaları ve Jetpack Glance widget altyapısı var. | OEM/SDK matrisi, Room upgrade/downgrade, R8 release ve Android ikon ailesi: F05/F06/F12/F20. |
| **iOS sorumlusu** | WidgetKit, paylaşım uzantısı ve APNs ayar altyapısı mevcut. | F01 sonrası sandbox/production APNs, signing, iOS 18.2 cihaz matrisi ve background bildirimleri: F12/F16. |
| **Desktop sorumlusu** | DMG/MSI/DEB hedefleri, videonun “as picked” kararı belgeli. | Üç OS’de paket imzalama/kurulum/güncelleme smoke, 50 MB dosya akışı: F04/F12. |
| **Postgres/Supabase DBA** | 69 migration, üyelik ve yetki kontrolleri ile retention işi var. | Gerçek RLS rol matrisi, migration idempotency, 90 günlük gizleme ve grup switch: F03/F04/F14. |
| **Edge/API ekibi** | Push, unfurl ve export sınırları ve bazı Deno testleri var. | ES256/tip, SSRF egress, büyük export, teslimat alarmı ve log redaksiyonu: F01/F02/F08/F09/F10. |
| **AppSec/kriptografi** | E2EE, sender key, RLS ve yedekleme niyeti belgeli. | TOFU, cihaz anahtarı/oturum deposu, grup downgrade ve bağımsız denetim: F07/F09/F13/F14. |
| **KVKK/DPO/hukuk** | DSAR, hesap silme ve retention için kaynak yol mevcut. | Gizlenen mesajın geri gelişi, büyük dışa aktarım, log saklama, politika ve hak talebi SLA’sı: F03/F08/F10/F21. |
| **DevOps/SRE/release** | Bakım notları ve doğrulama betikleri var. | CI, sabit araç sürümü, migration sırası, APNs alarmı, imza/provenance, rollback runbook’u: F01/F04/F12/F16/F21. |
| **QA/otomasyon** | 202 test dosyası; 3 PGlite + 10 Deno testi ve statik widget/push kontrolleri geçti. | Çalıştırılmış kapsamı ölçün, 141 QA kutusunu kanıtla imzalayın, F17 yanlış pozitifini düzeltin, cihaz/erişilebilirlik testi kurun. |
| **UI tasarım/marka** | Design-system ve azaltılmış hareket incelemesi var. | Ortak marka simgesi, 28 dosyalık borç, silme/E2EE bilgilendirmesi: F03/F18/F20. |
| **Erişilebilirlik uzmanı** | QA listelerinde VoiceOver/TalkBack, font ve widget senaryoları anılıyor. | Gerçek ekran okuyucu, kontrast, büyütülmüş metin, RTL ve Reduce Motion testlerini sign-off ile tamamlayın: F16/F18. |
| **Yerelleştirme/UX yazarı** | Dizgiler kaynaklaştırılmış; kısmi Türkçe paylaşım mevcut. | TR pazar hedefiyse tam çeviri; silme ve kripto iddiaları için ürün/hukuk onayı: F03/F07/F11. |
| **Destek/trust & safety** | Bildir, engelle ve hesap akışları için kaynaklar mevcut. | Push kaybı, geri görünen mesaj, kötüye kullanım ve DSAR için destek makroları/eskalasyon: F01/F03/F08/F21. |
| **FinOps/analitik** | Link-preview limitleri, 50 MB medya ve 100 MiB export sınırı belirli. | Gerçek trafik/latency/egress, cron ve export maliyeti/SLO ölçümü: F08/F09/F21. |
| **Teknik yazım/lisans uyumu** | README ve 57 ADR kapsamlı karar izi sağlar. | ADR durumları, kırık link, changelog, font/bağımlılık lisans bildirimi ve politika bağlantıları: F15/F21. |

## 6. Güvenlik söylemi ve yayın onayı

1. **Doğrudan yeni sohbet:** E2EE ve key pinning kodu vardır; ilk anahtar doğrulanmamış TOFU’dur. “Sunucu ilk temastan itibaren asla anahtar değiştiremez” iddiası desteklenmez (F07).
2. **Grup:** Sender-key kodu ve migration’ları vardır ancak switch varsayılan kapalı, sunucu rolüyle açılır ve rollback mümkündür (F14). Gerçek projenin etkinlik durumu bilinmiyor.
3. **Legacy/offline:** Mevcut tüm mesaj ve medya türlerinin kendiliğinden E2EE olduğunu varsaymayın. Metadata, yerel DB, widget/bildirim önizlemesi ve offline anahtar devamlılığını tehdit modeline ekleyin (F06/F13).
4. **Yetki:** SQL’de RLS/`auth.uid()`/`revoke execute` örnekleri ve geçen izole grup testleri var. **Tam canlı Supabase şema ve anon/authenticated/service-role matrisi test edilmeden** bütün endpoint’lere güvenlik onayı verilmez.
5. **Kullanıcı hakları:** F03 gizleme, F08 DSAR, F10 log ve F21 politika aynı veri yaşam döngüsünün parçalarıdır. Nihai KVKK/GDPR değerlendirmesi hukuk/DPO’nun işidir.

### Ölçülebilir GO kapısı

| İmza sahibi | Beklenen kanıt | Durum |
|---|---|---|
| Backend + iOS | ES256 doğrulama testi ve APNs sandbox/production gerçek cihaz bildirimi; başarısızlık alarmı | **Açık** |
| DB + KVKK | 91 günlük gizleme sorgusu, migration uygulanma teyidi ve gizlilik metni uyumu | **Açık** |
| Android/KMP DB | 1–21 Room şema JSON’u, gerçek upgrade/rollback, outbox ve anahtar sürekliliği | **Açık** |
| DevOps/Release | PR CI build/test/check, imzalı paket, sürüm/secrets kontrolü | **Açık** |
| QA + UX | 141 QA maddesinde sürüm/cihaz/kişi/tarih kanıtı, ortak launcher ikonu | **Açık** |
| AppSec + Ürün | TOFU/grup E2EE tehdit modeli, gerçek RLS rol matrisi ve kalan risk kabulü | **Açık** |

**Sıra:** Önce F01/F02 ve F03; sonra CI, Room migration/rollback, mağaza config/ikon ve QA (F04/F05/F06/F12/F16/F20). Ardından DSAR ölçeklendirme, SSRF egress, log redaksiyonu, dil, dokümantasyon ve operasyon borcunu planlayın. P0 için yazılı risk kabulü yerine **düzeltme ve doğrulama** önerilir.

## 7. Dosya ekini okuma kılavuzu

[MetoChat_Dosya_Eki_2026-10-30.csv](MetoChat_Dosya_Eki_2026-10-30.csv) UTF-8 BOM ve standart CSV quoting kullanır; Excel/Sheets veya `pandas.read_csv(..., encoding='utf-8-sig')` ile açılabilir. **Tam 1.900 veri satırı** vardır. `yol (HEAD)` ve tam içerik `sha256` dosyayı kesin eşleştirir; `içerik kanıtı` o dosyanın başlığı/sembolü/SQL nesnesi/XML kökü/görsel ölçüsü gibi özgül gözlemdir. `ana rapor bulgusu` boşsa “onaylı” değildir; yalnızca bu öncelikli listede kodu yoktur. `rol` birincil sorumlu ekip önerisidir.

**Yöntem uyarısı:** 1.900 dosya tek tek programatik olarak okundu; kritik akışlar ayrıca elle incelendi. Otomatik satırlardaki “ayrıştırıldı/statik okundu” ifadesi bir güvenlik, çalışma zamanı veya cihaz onayı yerine geçmez. Canlı ürün, erişilebilirlik, performans, mağaza kabulü ve bütün kod yolları için uzman entegrasyon/cihaz testi gerekir.
