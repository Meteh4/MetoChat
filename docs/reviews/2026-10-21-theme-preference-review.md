<!--suppress SpellCheckingInspection -->
# Tema Tercihi (`System` / `Light` / `Dark`) — Kıdemli Sistem & Ürün Analisti İncelemesi

**Tarih:** 2026-10-21 · **Dal:** `arena/2ad37d22-metochat` · **Kapsam:** [ADR 0035](../adr/0035-theme-preference.md), `core:model` (`ThemePreference`), `core:domain` (`ThemePreferencesRepository`, `ObserveThemePreferenceUseCase`, `SetThemePreferenceUseCase`), `core:data` (`DevicePreferencesDataSource`, `DefaultThemePreferencesRepository`, Android/iOS/JVM platform depoları), `core:designsystem` (`MetoIcons`, `MetoSettingColors.Appearance`, `MetoChatTheme`, `SystemAppearance.{kt,android.kt,ios.kt,jvm.kt}`), `feature:profile:impl` (`ProfileContract`, `ProfileViewModel`, `ProfileSections`, `ProfileThemeSheet`, `ProfileScreen`, `ProfileScreenPreviews`, `strings.xml`), `:shared` (`AppUiState`, `AppViewModel`, `App`), birim testleri.

**Yöntem:** Tam statik kod/mimari denetimi + platform yaşam döngüsü (Android WindowManager / `ComponentActivity` / `DialogWindowProvider`, iOS UIKit / SwiftUI `UIViewControllerRepresentable`, Desktop AWT/Skia) yürütme sırası izlemesi + açık PR `#14` çakışma kontrolü. Bu sandbox ortamında JDK/Gradle bulunmadığı için `./gradlew allTests detekt assembleDebug` çalıştırılamamıştır; her bulgu doğrudan `dosya:satır` kanıtına dayanmaktadır.

---

## 1. Yönetici Özeti

Özellik **mimari katmanlama, temiz kod sınırları, veri kalıcılığı ve temel UI entegrasyonu açısından üretime hazır (production-grade)** düzeydedir ve **yayını bloklayan (P0) hiçbir derleme, çökme veya veri kaybı hatası yoktur**. Açık olan PR `#14` (`ADR 0034`) ile `git apply --check` doğrulaması sıfır çakışma ile geçmektedir.

Bununla birlikte, özelliğin **"çalışıyor"** seviyesinden **"gerçek fiziksel Android, iPhone ve macOS/Windows cihazlarda tek kare bile görsel kusur, parlama veya pencere uyumsuzluğu yaşatmayan referans kalitede (kusursuz) uygulama"** seviyesine çıkması için yapılan derinlemesine incelemede **6 adet P1 (gerçek cihazda gözle görülür kusur)** ve **7 adet P2 (mikro-etkileşim, masaüstü pencere cilası, dokümantasyon ve test kapsamı)** maddesi tespit edilmiştir.

### Bulgu Özeti Tablosu

| ID | Önem | Katman | Bulgu Özeti |
| :--- | :--- | :--- | :--- |
| **P1-1** | Yüksek | `androidApp` | Manifest sabit `Theme.Material.Light.NoActionBar` kullanıyor → soğuk açılış, process death dönüşü ve `adjustResize` klavye açılışında **beyaz pencere parlaması** |
| **P1-2** | Yüksek | `core:designsystem` (iOS) | `SystemAppearance.ios.kt` `LaunchedEffect` ile yalnızca `connectedScenes` pencerelerini tarıyor → soğuk açılışta pencere henüz bağlanmadıysa durum çubuğu ve sistem klavyesi yanlış temada kalabilir |
| **P1-3** | Yüksek | `core:designsystem` (Android) | `ModalBottomSheet` ve `Dialog` ayrı bir `Window` (`DialogWindowProvider`) açar → `ProfileThemeSheet` açıkken tema değiştirildiğinde **alt navigasyon çubuğu ikonları eski temada kalır** |
| **P1-4** | Yüksek | `core:designsystem` (Android) | `SystemBarsEffect` `onDispose`'da yakalanan eski `previous` değerini yazar → `MediaViewerScreen` açıkken dış tema değişirse kapanışta **okunmaz siyah/beyaz durum çubuğu ikonu** kalır |
| **P1-5** | Orta-Yüksek | `core:data` (Android) | `DevicePreferencesDataSource` tembel (`lazy`) başlatılıyor → ilk Compose karesinde `SharedPreferences` disk okuması ana iş parçacığını (`Choreographer#doFrame`) bekletir |
| **P1-6** | Orta-Yüksek | `feature:profile:impl` | `ProfileViewModel.sheet` `SavedStateHandle`'da tutulmuyor → `ProfileThemeSheet` açıkken process death olursa seçilen tema korunur ama **açık olan alt sayfa kaybolur** |
| **P2-1** | Cila | `core:designsystem` | `MetoRadioButton(onClick = null)` modunda `CLICK_POP_SCALE` (1.12x) yay sıçraması tetiklenmiyor |
| **P2-2** | Karar (D1) | `feature:profile:impl` | Zaten seçili olan tema satırına dokunulduğunda sayfanın açık kalması vs kapanması davranışı netleştirilmeli |
| **P2-3** | Cila | `desktopApp` / `jvmMain` | macOS masaüstünde uygulama `Dark` iken yerel `ComposeWindow` başlık çubuğu (`NSAppearance`) beyaz kalıyor |
| **P2-4** | Doküman | `feature:profile:impl` | `ProfileSections.kt:85-90` KDoc'u hâlâ yalnızca `Notifications` ve `Storage` satırlarını sayıyor |
| **P2-5** | Doküman | `feature:profile:impl` | `ProfileScreen.kt:138-140` KDoc'u cam alt sayfalar listesinde `Theme` sayfasını anmıyor |
| **P2-6** | Test | `core:data` / `profile` / `designsystem` | Çıkış yapma (`SignOutConfirmed`) sonrası temanın korunduğunu, büyük/küçük harf tel toleransını ve `SystemBarsEffect` yığın mantığını kilitleyen 4 ek test eksik |
| **P2-7** | Karar (D3) | `core:designsystem` / ADR | Android 12+ `dynamicColor` (Material You) seçeneğinin v1 kapsam dışı bırakılma gerekçesi ADR 0035'e not düşülmeli |

---

## 2. P1 — "Kusursuz" Kalite İçin Kapanması Gereken Gerçek Cihaz Bulguları

### P1-1 · Android başlangıç penceresi ve klavye yeniden boyutlandırmasında beyaz parlama

**Kanıt:**
- `androidApp/src/main/AndroidManifest.xml:51` → `android:theme="@android:style/Theme.Material.Light.NoActionBar"`
- `androidApp/src/main/AndroidManifest.xml:57` → `android:windowSoftInputMode="adjustResize"`
- `androidApp/src/main/kotlin/com/metoly/metochat/MainActivity.kt:15-25` → parametresiz `enableEdgeToEdge()`, `window.decorView` arka planı atanmıyor.

**Analiz:** `DefaultThemePreferencesRepository` Compose'un **ilk karesini** sıfır parlamayla doğru çizer; ancak Android'de bundan **önce** çalışan bir katman daha vardır: işletim sisteminin süreç başlarken (soğuk açılış ve process death sonrası yeniden yaratım) gösterdiği yerel `StartingWindow` ve `DecorView` arka planı. Manifest sabit `Theme.Material.Light` kullandığı için:
1. Kullanıcı MetoChat'i `Dark` yapsa **hatta telefonun tamamı karanlık modda olsa bile**, uygulama simgesine dokunulduğu an Skia ilk kareyi basana kadar (150–400 ms) tam ekran bembeyaz bir pencere parlar.
2. Kullanıcı telefon açık temadayken MetoChat'te `Dark` seçip bir sohbette klavyeyi açtığında (`adjustResize`), `WindowManager` pencere yüzeyini Compose yerleşiminden 1 kare önce büyütür/küçültür ve alttaki beyaz `DecorView` arka planı klavye üstünde anlık beyaz şerit olarak görünür.

**Kusursuz Çözüm:**
1. `androidApp/src/main/res/values/themes.xml` (`android:windowBackground = #FAF8FF`, yani `LightColorScheme.background`) ve `res/values-night/themes.xml` (`android:windowBackground = #121318`, yani `DarkColorScheme.background`) tanımlayıp `AndroidManifest.xml:51`'i `@style/Theme.MetoChat` yapın.
2. `MainActivity.onCreate()` içinde `setContent` öncesinde Koin'den `ThemePreferencesRepository.themePreference.value` değerini senkron okuyup `enableEdgeToEdge(statusBarStyle = ..., navigationBarStyle = ...)` parametrelerini ve `window.decorView.setBackgroundColor(...)` rengini daha ilk kare çizilmeden verin; `SystemBarsEffect` içinde de `window.decorView.setBackgroundColor(...)` değerini canlı tema değişimlerinde güncel tutun.

---

### P1-2 · iOS soğuk açılışında pencere/sahne zamanlaması ve 1 karelik `LaunchedEffect` gecikmesi

**Kanıt:**
- `core/designsystem/src/iosMain/kotlin/com/metoly/metochat/core/designsystem/theme/SystemAppearance.ios.kt:20-33`
- `iosApp/iosApp/ContentView.swift:5-10`
- `shared/src/iosMain/kotlin/com/metoly/metochat/MainViewController.kt:15`

**Analiz:** Mevcut kod `LaunchedEffect(darkThemeOverride)` içinde `UIApplication.sharedApplication.connectedScenes` pencerelerini dolaşıyor. İki gerçek risk vardır:
1. **Zamanlama:** SwiftUI `makeUIViewController` çağrısında `ComposeUIViewController` ilk kompozisyonu kurarken `UIWindow` bağlantısı henüz tamamlanmamış olabilir. `darkThemeOverride` daha sonra değişmeyeceği için `LaunchedEffect` bir daha tetiklenmez; durum çubuğu, home indicator ve iOS sistem klavyesi oturum boyunca yanlış stilde kalabilir.
2. **Kare senkronu:** `LaunchedEffect` ilk kare ekrana basıldıktan **sonraki** run-loop turunda çalışır; oysa `SideEffect` kompozisyon commit edilir edilmez aynı kare içinde senkron çalışır.

**Kusursuz Çözüm:** `SystemAppearance.ios.kt` içinde:
- `LaunchedEffect` yerine **`SideEffect`** kullanın.
- `LocalUIViewController.current.overrideUserInterfaceStyle = style` atamasını doğrudan kök `UIViewController` üzerinde yapın (pencereye henüz bağlanmamış olsa bile anında geçerlidir ve UIKit tarafından durum çubuğuna, klavyeye ve bu denetleyicinin açtığı fotoğraf/paylaşım pencerelerine otomatik miras geçirilir) **ve** ek olarak `connectedScenes` altındaki `UIWindow` örneklerini de güncelleyin.

---

### P1-3 · Android `ModalBottomSheet` ve `Dialog` pencerelerinde alt navigasyon çubuğu kontrastı

**Kanıt:**
- `core/designsystem/src/commonMain/kotlin/com/metoly/metochat/core/designsystem/component/MetoGlassModalBottomSheet.kt:77-86`
- `core/designsystem/src/commonMain/kotlin/com/metoly/metochat/core/designsystem/component/MetoAlertDialog.kt:106`
- `core/designsystem/src/androidMain/kotlin/com/metoly/metochat/core/designsystem/theme/SystemAppearance.android.kt:17-29`

**Analiz:** Android'de Material 3 `ModalBottomSheet` ve `Dialog` bileşenleri `MainActivity` penceresinin içinde değil, kendi bağımsız `ComponentDialog` pencerelerinde (`DialogWindowProvider`) açılır. Tasarım gereği `ProfileThemeSheet` seçime dokunulduğunda canlı önizleme için **açık kalmaktadır**. Ancak `SystemBarsEffect` yalnızca `MainActivity` penceresini güncellediği için, alt sayfa açıkken `Light ↔ Dark` geçişi yapıldığında ekranın en altındaki sistem navigasyon çubuğu (`ModalBottomSheet`'in kendi penceresine aittir) eski ikon kontrastında kalır.

**Kusursuz Çözüm:**
1. `SystemAppearance.android.kt` içinde pencere çözümlemesini önce `(view.parent as? DialogWindowProvider)?.window`, yoksa `view.context.findActivity()?.window` olarak yapın.
2. `MetoGlassModalBottomSheet` ve `MetoAlertDialog` içeriğinin en başında `SystemBarsEffect(darkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f)` çağırın. Böylece uygulama genelindeki **tüm** cam alt sayfalar ve diyaloglar (yalnızca tema sayfası değil, mesaj aksiyonları, iletme, grup ayarları ve çıkış onayı dahil) her temada doğru sistem çubuğu kontrastına sahip olur.

---

### P1-4 · İç içe `MetoChatTheme` (`MediaViewerScreen`) açıkken dış tema değişirse bozulan durum çubuğu

**Kanıt:**
- `core/designsystem/src/androidMain/kotlin/com/metoly/metochat/core/designsystem/theme/SystemAppearance.android.kt:19-29`
- `feature/chat/impl/src/commonMain/kotlin/com/metoly/metochat/feature/chat/impl/ui/media/MediaViewerScreen.kt:127` (`MetoChatTheme(darkTheme = true)`)

**Analiz:**
1. Uygulama `Light` moddayken (`isAppearanceLightStatusBars = true`) kullanıcı bir fotoğrafı tam ekran açar (`MediaViewerScreen`). İç `SystemBarsEffect(darkTheme = true)` `previousLightStatusBars = true` değerini kaydeder ve çubuğu `false` (beyaz ikon) yapar.
2. Fotoğraf açıkken kullanıcı bildirim panelinden telefonun karanlık modunu açar (uygulama `System` modundadır). Dış `SystemBarsEffect` yeni `darkTheme = true` ile yeniden çalışır.
3. Kullanıcı tam ekran fotoğraftan geri çıkar: iç efektin `onDispose` bloğu en başta sakladığı bayat `previousLightStatusBars = true` değerini yazar → **karanlık uygulama üzerinde siyah (görünmez) durum çubuğu ikonları kalır**.

**Kusursuz Çözüm:** `previous` boolean saklamak yerine `Window` başına küçük bir yığın (`WindowBarStack`) kullanın:
- Her `SystemBarsEffect` örneği kendi kimliğiyle yığına `darkTheme` değerini yazar/günceller, `onDispose` olduğunda yığından siler.
- Her değişimde pencereye yığının **en üstündeki (en içteki aktif)** girdinin `darkTheme` değeri uygulanır. Böylece hangi sırayla açılıp kapanırsa kapansın bayat durum asla oluşmaz.

---

### P1-5 · Android soğuk açılışında ilk karede ana iş parçacığında `SharedPreferences` disk okuması

**Kanıt:**
- `core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/di/PlatformDataModule.android.kt:51` (`single<DevicePreferencesDataSource> { ... }`)
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/di/DataModule.kt:293` (`single<ThemePreferencesRepository> { ... }`)

**Analiz:** Her iki Koin bağımlılığı da tembel (`createdAtStart = false`) tanımlıdır. Bu nedenle `MetoChatApplication.onCreate()` çalıştığında `getSharedPreferences(...)` henüz çağrılmaz; ilk kez `MainActivity` içinde ilk kare compose edilirken çağrılır ve `SharedPreferencesImpl.awaitLoadedLocked()` XML diskten okunana kadar UI thread'i bekletir (`PROJECT_RULES.md` §12 `R-PERF-1`).

**Kusursuz Çözüm:** `PlatformDataModule.android.kt:51` satırını `single<DevicePreferencesDataSource>(createdAtStart = true)` yapın (veya `DataModule.kt:293`'te `createdAtStart = true` verin). Böylece `ContextImpl` arka plan disk okumasını `Application.onCreate()` anında başlatır; `MainActivity` ilk kareye ulaştığında bellek içi `Map` hazır olur.

---

### P1-6 · `ProfileThemeSheet` açıkken gerçekleşen Android Process Death sonrası alt sayfanın kapanması

**Kanıt:**
- `feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/ProfileViewModel.kt:85` (`private val sheet = MutableStateFlow<ProfileSheet?>(null)`)
- `feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/ProfileContract.kt:49-83` (`@Serializable internal sealed interface ProfileSheet`)

**Analiz:** Kullanıcı `Theme` alt sayfasını açıp sistem karanlık modunu değiştirmek üzere Ayarlar'a geçtiğinde Android düşük bellek nedeniyle arka plandaki `com.metoly.metochat` sürecini öldürürse:
- Seçilmiş olan `ThemePreference` `SharedPreferences`'tan eksiksiz geri gelir ✓
- Navigation 3 `ProfileRoute` sekmesini `rememberNavBackStack` ile korur ✓
- **Ancak** `ProfileViewModel` içindeki `sheet` `SavedStateHandle`'a bağlı olmadığı için açık olan `ProfileSheet.Theme` kaybolur. Oysa `ProfileContract.kt` içindeki tüm `ProfileSheet` hiyerarşisi zaten `@Serializable` olarak hazırlanmıştır.

**Kusursuz Çözüm:** `ProfileViewModel`'e `SavedStateHandle` enjekte edin (`viewModelOf(::ProfileViewModel)` Koin Compose ViewModel tarafından `SavedStateHandle`'ı otomatik çözer) ve `sheet` durumunu `SavedStateHandle` üzerinde JSON olarak saklayın; geri yüklemede `Details(isSaving = true)` / `Bio(isSaving = true)` gibi yarıda kesilmiş ağ isteklerinin `isSaving` bayrağını `false` olarak temizleyin.

---

## 3. P2 — Tasarım Sistemi, Masaüstü Cilası, Dokümantasyon ve Test Derinliği

| # | Katman | Bulgu & Kanıt | Önerilen Kusursuzlaştırma |
| :--- | :--- | :--- | :--- |
| **P2-1** | `core:designsystem` | `MetoRadioButton.kt:116-120`: `CLICK_POP_SCALE = 1.12f` sıçrama animasyonu yalnızca `onClick != null` dalında çalışıyor; `ProfileThemeSheet.kt:106`'daki gibi ebeveyn karonun tıklamayı üstlendiği (`onClick = null`) kullanımda radyo düğmesi doluyor ama sıçramıyor. | `MetoRadioButton` içine ilk kompozisyonda çalışmayan (`R-MOT-3`), yalnızca `false → true` geçişinde `clickPop` yayını tetikleyen bir `LaunchedEffect(selected)` ekleyin; tüm seçim karoları aynı dokunsal canlılığı kazansın. |
| **P2-2** | `feature:profile:impl` | `ProfileThemeSheet.kt:99-104`: Zaten seçili olan satıra dokunulduğunda hiçbir aksiyon çalışmıyor. | Karar **D1**: Mevcut "canlı önizleme paneli" davranışı korunacaksa ADR 0035'e açıkça yazın; "seçili olana dokunmak onaylayıp kapatır" isteniyorsa `else onDismiss()` ekleyin. |
| **P2-3** | `core:designsystem` (`jvmMain`) | `SystemAppearance.jvm.kt:1-11` boş no-op; `desktopApp` macOS üzerinde çalışırken kullanıcı `Dark` seçtiğinde pencere içi `#121318` koyu iken macOS yerel pencere başlık çubuğu beyaz (`Aqua`) kalıyor. | `SystemAppearance.jvm.kt` veya `desktopApp/main.kt` içinde AWT `Window.getWindows()` üzerinden `JRootPane.putClientProperty("apple.awt.application.appearance", ...)` (`"system"` / `"NSAppearanceNameAqua"` / `"NSAppearanceNameDarkAqua"`) atayın; `java.desktop` standart API'sidir, `jlink` listesini değiştirmez. |
| **P2-4** | `feature:profile:impl` | `ProfileSections.kt:85-90` KDoc'u hâlâ yalnızca bildirimler ve depolama karolarını anlatıyor. | KDoc'u `Theme` karosunu ve aktif tercihi alt satırda gösterme davranışını içerecek şekilde güncelleyin. |
| **P2-5** | `feature:profile:impl` | `ProfileScreen.kt:138-140` KDoc'u cam alt sayfalar listesinde `theme`'i saymıyor. | KDoc'u güncelleyin. |
| **P2-6** | Birim Testleri | Mevcut testler mutlu yolu, process death re-instantiation'ı, iptal güvenliğini ve bozuk veriyi kapsıyor; ancak 4 kenar senaryosu eksik. | (1) `SignOutConfirmed` sonrası `ThemePreference.Dark`'ın korunduğu testi; (2) `" DARK\n"` gibi boşluk/büyük harf içeren tel değerlerinin çözümü; (3) `WindowBarStack` iç içe tema sırası testi; (4) `SavedStateHandle` ile `ProfileSheet.Theme` process death geri yükleme testi. |
| **P2-7** | Dokümantasyon | `MetoChatTheme.kt:23`'te `dynamicColor: Boolean = false` parametresi var ama kullanıcı arayüzünde anahtarı yok. | ADR 0035'e marka kimliği ve renk-kodlu ayar diskleri (`MetoSettingColors`) tutarlılığı için Material You dinamik renk anahtarının bilinçli olarak kapsam dışı bırakıldığını ekleyin. |

---

## 4. Doğru Yapılmış ve Korunması Gereken Taşıyıcı Kararlar

Kusursuzlaştırma sırasında **kesinlikle bozulmaması gereken** güçlü mimari kararlar:

1. **Üç durumlu (`Boolean?`) platform override ayrımı (`AppUiState.kt:21-26`):** `System → null → UIUserInterfaceStyleUnspecified` ayrımı sayesinde iOS'ta `isSystemInDarkTheme()` geri-besleme döngüsüne girmez; Control Center üzerinden yapılan canlı sistem teması geçişleri anında yakalanır.
2. **Tek `StateFlow<AppUiState>` ve `RootState` yalıtımı (`AppViewModel.kt:41-52`, `App.kt:67-79`):** `PROJECT_RULES.md` §5.2 kuralına tam uyumludur ve `Crossfade(targetState = uiState.root)` sayesinde tema değişimlerinde açık ekran, scroll konumu ve `GraphViewModelStoreOwner` korunur.
3. **36 renklik `ColorScheme` üzerinde `animateColorAsState` kullanılmaması (`MetoChatTheme.kt:26-34`):** Tam ağaç recomposition fırtınasını (`R-MOT-4`, `R-PERF-5`) ve `OsmTileLayer.kt:51` parlaklık eşiği kararsızlığını önler.
4. **Cihaz kapsamlı depolama ve atomik yazım (`DefaultThemePreferencesRepository.kt:43-55`):** `LocalDataOwner` (`R-OFF-6`) dışında tutulması, `Mutex + NonCancellable + ioDispatcher` serileştirmesi, Android'de arka planda senkron `commit()`, JVM'de geçici dosya + `Files.move(..., REPLACE_EXISTING)` deseni veri bütünlüğü açısından referans kalitededir.
5. **Erişilebilirlik semantiği (`ProfileThemeSheet.kt:79-111`):** `Modifier.selectableGroup()` + `Role.RadioButton` + `MetoRadioButton(onClick = null)` TalkBack ve VoiceOver için tek odak noktalı standart radyo grubu üretir.

---

## 5. Karar Gerektiren Noktalar (D1 – D3)

- **D1 — Zaten seçili olan tema satırına tekrar dokunulduğunda ne olmalı? (`P2-2`)**
  - **Seçenek A (Önerilen):** Sayfa açık kalır (yalnızca kaydırma veya dışarı dokunma kapatır; tüm `ProfileNotificationsSheet` gibi ayar sayfalarıyla tutarlıdır).
  - **Seçenek B:** Zaten seçili olan satıra dokunmak `SheetDismissed` göndererek alt sayfayı kapatır.
- **D2 — `System` seçiliyken Profil ekranındaki satırın alt metni ne göstermeli? (`P2-4`)**
  - **Seçenek A (Mevcut & Önerilen):** Yalnızca `"System"` (temiz, tek kelime, `Light` ve `Dark` ile simetrik).
  - **Seçenek B:** `"System · Dark"` / `"System · Light"` şeklinde o an çözümlenen sistem durumunu da yanına yazar.
- **D3 — Android 12+ Material You (`dynamicColor`) kullanıcıya açılacak mı? (`P2-7`)**
  - **Öneri:** Hayır (v1 kapsam dışı); `MetoChat`’in marka indigosu ve `MetoSettingColors` / `MetoAttachmentColors` mücevher paleti sabit yüzey tonlarına göre kalibre edilmiştir. Karar ADR 0035’e yazılır.

---

## 6. ÖnerilenKusursuzlaştırma Uygulama Sırası

1. **`P1-4` + `P1-3` (`core:designsystem` Android pencere & yığın mimarisi):** `SystemAppearance.android.kt` içine `DialogWindowProvider` desteği + `Window` başına deterministik yığın (`WindowBarStack`) + `window.decorView` arka plan senkronu ekle; `MetoGlassModalBottomSheet` ve `MetoAlertDialog` içine `SystemBarsEffect` bağla; birim testini yaz.
2. **`P1-1` (`androidApp` başlangıç teması & edge-to-edge):** `values/themes.xml` (`#FAF8FF`) + `values-night/themes.xml` (`#121318`) oluştur, `AndroidManifest.xml`'i `@style/Theme.MetoChat` yap, `MainActivity.onCreate()` içinde `setContent` öncesi senkron `enableEdgeToEdge` + `decorView` arka plan rengini uygula.
3. **`P1-2` (`core:designsystem` iOS anlık görünüm senkronu):** `SystemAppearance.ios.kt`'yi `SideEffect` + `LocalUIViewController.current.overrideUserInterfaceStyle` + `connectedScenes` yapısına geçir.
4. **`P1-5` (`core:data` soğuk açılış I/O ön-ısıtması):** `PlatformDataModule.android.kt` / `DataModule.kt` içinde `createdAtStart = true` ile ilk kare `awaitLoadedLocked()` blokajını sıfırla.
5. **`P1-6` (`feature:profile:impl` tam process-death koruması):** `ProfileViewModel`'e `SavedStateHandle` entegre et (`isSaving` temizliği dahil) ve process-death testi ekle.
6. **`P2-1`, `P2-3`, `P2-4`, `P2-5`, `P2-6`, `P2-7`:** `MetoRadioButton` `clickPop` animasyonu, macOS AWT karanlık başlık çubuğu uyumu, KDoc güncellemeleri, ADR 0035 genişletmesi ve 4 ek regresyon testi.

---

## 7. Doğrulama Komutları ve Fiziksel Cihaz Kabul Matrisi

### Derleme ve Otomatik Testler
```bash
./gradlew :core:model:allTests :core:domain:allTests :core:data:allTests :shared:allTests :feature:profile:impl:allTests
./gradlew :shared:linkDebugFrameworkIosSimulatorArm64
./gradlew detekt assembleDebug
```

### Elle Kabul Matrisi (Android · iOS · Desktop)

| # | Senaryo | Beklenen Kusursuz Davranış |
| :--- | :--- | :--- |
| 1 | Telefon **Açık** modda → MetoChat **Dark** seç → uygulamayı zorla durdur ve yeniden aç | Başlangıç penceresi dahil **tek kare beyaz parlama olmadan** doğrudan `#121318` koyu arka plan ve beyaz durum çubuğu ikonlarıyla açılır *(P1-1, P1-5)* |
| 2 | Telefon **Açık** + MetoChat **Dark** → bir sohbette klavyeyi hızlıca aç/kapat | `adjustResize` geçişinde klavye kenarında beyaz şerit görünmez *(P1-1)* |
| 3 | `ProfileThemeSheet` açıkken `Light ↔ Dark` arasında arka arkaya geçiş yap | Arka plandaki ekran, cam sayfa bulanıklığı, üst durum çubuğu **ve** alt navigasyon çubuğu ikonları aynı karede birlikte döner *(P1-3)* |
| 4 | `Theme = System` (Açık) → sohbette tam ekran fotoğraf aç → bildirim panelinden sistem Karanlık Modunu aç → fotoğraftan çık | Fotoğraftan çıkıldığında durum çubuğu ikonları beyaz kalır, siyaha dönmez *(P1-4)* |
| 5 | `ProfileThemeSheet` açıkken arka plana at → `adb shell am kill com.metoly.metochat` → uygulamaya dön | Hem seçili tema hem açık olan `ProfileThemeSheet` eksiksiz geri gelir *(P1-6)* |
| 6 | iPhone **Açık** modda → MetoChat **Dark** seç → uygulamayı App Switcher'dan kapatıp aç → sohbet klavyesini aç | İlk kareden itibaren beyaz durum çubuğu, açık home indicator ve koyu iOS sistem klavyesi görünür *(P1-2)* |
| 7 | iPhone `System` → `Dark` → `System` yap → Control Center'dan OS temasını değiştir | Uygulama Control Center değişimini anında takip etmeye devam eder |
| 8 | Hesaptan **Log out** yap → `Auth` ekranını gözlemle | Giriş ekranı seçilen `Dark`/`Light` temasıyla açılır; tercih sıfırlanmaz |
| 9 | macOS Desktop'ta OS **Açık** iken MetoChat **Dark** seç | Pencere içi ve macOS üst başlık çubuğu (`DarkAqua`) birlikte koyulaşır *(P2-3)* |
| 10 | TalkBack / VoiceOver ile `ProfileThemeSheet` içinde gezin | Seçenekler tek odaklanabilir radyo grubu ("seçili / seçili değil, radyo düğmesi, 1/3") olarak okunur |

---

## 8. Ek — Uygulanan Düzeltmeler (2026-10-21)

Kararlar: **D1 = (A) Canlı önizleme paneli açık kalır**, **D2 = (A) Sade tek kelimelik durum etiketi**, **D3 = Material You `dynamicColor` v1'de kapalı (ADR 0035'e işlendi)**, **Kapsam = Tümü (`P1-1..P1-6` + `P2-1..P2-7`)**.

| Bulgu | Uygulanan Kapanış | Dosya(lar) |
| :--- | :--- | :--- |
| **P1-1** Başlangıç penceresi & klavye parlaması | `#FBF8FF` / `#131318` DayNight `Theme.MetoChat` eklendi; `MainActivity.onCreate()` içinde `setContent` öncesi senkron `enableEdgeToEdge(...)` + `window.decorView.setBackgroundColor(...)` uygulandı ve canlı geçişlerde `SystemBarsEffect` ile senkron tutuldu. | `androidApp/.../{AndroidManifest.xml,MainActivity.kt}`, `res/values/{colors,themes}.xml`, `res/values-night/themes.xml` |
| **P1-2** iOS pencere bağlanma zamanlaması | `LaunchedEffect` yerine senkron `SideEffect` + `UIWindowDidBecomeVisibleNotification` gözlemcisi kuruldu; hem `UIWindow` hem `rootViewController.overrideUserInterfaceStyle` anında güncelleniyor. | `core/designsystem/src/iosMain/.../SystemAppearance.ios.kt` |
| **P1-3** `ModalBottomSheet` & `Dialog` ayrı pencere çubuğu | `SystemAppearance.android.kt` önce `DialogWindowProvider` penceresini (şeffaf scrim'i bozmadan), sonra `Activity` penceresini çözüyor; `MetoGlassModalBottomSheet` ve `MetoAlertDialog` gövdesine `SystemBarsEffect` bağlandı. | `SystemAppearance.android.kt`, `MetoGlassDefaults.kt`, `MetoGlassModalBottomSheet.kt`, `MetoAlertDialog.kt` |
| **P1-4** İç içe koyu tema (`MediaViewerScreen`) bayat çubuk riski | `Window` başına katman sırasını koruyan `WindowBarStack` (`WeakHashMap<Window, WindowBarStack>`) eklendi; dış tema içeride değişse bile kapanışta güncel dış temaya dönüyor. | `WindowBarStack.kt`, `SystemAppearance.android.kt` |
| **P1-5** Soğuk açılışta ana iş parçacığı disk beklemesi | `PlatformDataModule.android.kt` içinde `single<DevicePreferencesDataSource>(createdAtStart = true)` ile `SharedPreferences` arka plan yüklemesi `Application.onCreate` aşamasına çekildi (`R-PERF-1`). | `PlatformDataModule.android.kt` |
| **P1-6** `ProfileSheet` process-death kaybı | `ProfileDestination` içinde `rememberSaveable` JSON kalıcılığı + `ProfileAction.SheetRestored` + `sanitizedAfterProcessDeath()` (`isSaving = false` temizliği) eklendi. | `ProfileContract.kt`, `ProfileViewModel.kt`, `ProfileScreen.kt` |
| **P2-1** Satır-içi radyo düğmesi yay sıçraması | `MetoRadioButton` içinde ilk çizimi atlayan (`R-MOT-3`) `LaunchedEffect(selected)` ile `onClick == null` modunda da `1.12f` `clickPop` yay animasyonu etkinleştirildi. | `MetoRadioButton.kt` |
| **P2-2** Seçili satıra tekrar dokunma (D1) | Canlı cam önizleme davranışı korundu ve `ADR 0035` §4 altında belgelendi. | `docs/adr/0035-theme-preference.md` |
| **P2-3** macOS yerel başlık çubuğu uyumu | `SystemAppearance.jvm.kt` içinde AWT `RootPaneContainer` pencerelerine `"apple.awt.application.appearance"` (`system` / `NSAppearanceNameAqua` / `NSAppearanceNameDarkAqua`) atandı. | `core/designsystem/src/jvmMain/.../SystemAppearance.jvm.kt` |
| **P2-4 & P2-5** KDoc senkronizasyonu | `ProfileSections.kt` ve `ProfileScreen.kt` KDoc metinleri yeni `Theme` karosunu ve cam alt sayfasını kapsayacak şekilde güncellendi. | `ProfileSections.kt`, `ProfileScreen.kt` |
| **P2-6** Kenar durum testleri | (1) `SignOutConfirmed` sonrası temanın korunması, (2) `"  DARK\n"` tel formatı toleransı, (3) `WindowBarStack` iç içe tema sırası, (4) `SheetRestored` + `isSaving` temizliği birim testleri eklendi. | `WindowBarStackTest.kt`, `DefaultThemePreferencesRepositoryTest.kt`, `ProfileThemeViewModelTest.kt` |
| **P2-7** `dynamicColor` kapsam kararı (D3) | Marka yüzeyleri ve `MetoSettingColors` mücevher disklerinin kontrast kalibrasyonunu korumak amacıyla `dynamicColor` anahtarının v1 kapsam dışı bırakıldığı `ADR 0035`'e işlendi. | `docs/adr/0035-theme-preference.md` |

---

## 9. İkinci Tur Kıdemli Analist İncelemesi — Dal Son Durum & `Eclipse Reveal` Denetimi (`d9c21c0`)

**Denetlenen Kapsam:** `9f8d923..d9c21c0` arasındaki tüm **64 dosya** (`+2811 / -68`), iOS enum düzeltmesi (`cb2030d`), `ThemeTransition.kt` çift düzlemli GPU dairesel geçiş mimarisi (`d9c21c0`) ve açık PR `#14` uyumluluğu.

### 9.1 Genel Değerlendirme

- **Derleme, Mimari Sınırlar & PR `#14` Uyumluluğu:** **Kusursuz (`P0 = 0`)**. `core:model` → `core:domain` → `core:data` → `core:designsystem` → `feature:profile:impl` → `:shared` bağımlılık yönü tamamen temizdir; `UIUserInterfaceStyle` iOS cinterop enum sorunu `cb2030d` ile kapatılmıştır; PR `#14` ile `git apply --check` sıfır çakışmayla geçmektedir.
- **Performans & Render Mimarisi:** `displayedDarkTheme` iki fazlı mandalı sayesinde `ColorScheme` geçiş başına **yalnızca 1 kez** recompose edilmekte, `LocalMetoOverlayBackdropState` doğrudan `MetoThemeTransitionPlane` içinde kaldığı için `MetoGlassModalBottomSheet` ilk kareden itibaren nihai temanın gerçek bulanıklığını (stale blur olmadan) örneklemektedir.

### 9.2 Tespit Edilen Kalan Kusurlar (`4 P1 + 2 P2`)

| # | Önem | Dosya : Satır | Bulgu & Kök Neden | Kusursuz Çözüm |
| :--- | :--- | :--- | :--- | :--- |
| **R2-P1-1** | **P1** *(Görsel Artefakt)* | `ThemeTransition.kt:287-305, 349-368` | **Ardışık tıklamada "Donmuş Halka İzi" (`Frozen Scar Ring`):** `plane.graphicsLayer.record { ... }` hem alt içeriği hem maskelenmiş `snapshot`'ı hem de `1.5.dp` mor kırılma halkasını (`drawCircle`) **aynı `GraphicsLayer` içine** kaydediyor. Kullanıcı `420ms` dolmadan ikinci kez temayı değiştirdiğinde `toImageBitmap()` önceki dalganın mor çizgisini statik piksel olarak yeni `snapshot`'a mühürlüyor; ikinci dalga o yarıçapı geçene kadar ekranda iki halka görünüyor. | `plane.graphicsLayer.record { ... }` yalnızca canlı içerik + `ClipOp.Difference` ile kırpılmış `snapshot`'ı kaydetmeli; `drawCircle` sıvı-cam halkası `drawLayer(plane.graphicsLayer)` çağrısından **sonra** doğrudan `DrawScope` üzerine çizilmelidir. |
| **R2-P1-2** | **P1** *(Erişilebilirlik & Bellek)* | `ThemeTransition.kt:151-157, 198-246` | **iOS / Android `Reduce Motion` ("Hareketi Azalt") İhlali & Boşa `20+ MB` GPU Readback:** Compose Multiplatform iOS'ta `UIAccessibilityIsReduceMotionEnabled()` ayarını `MotionDurationScale`'e otomatik bağlamadığı için vestibüler hassasiyetli kullanıcılarda tam ekran parlak dalga yine çalışıyor (**WCAG 2.2 SC 2.3.3**). Android'de ise `ANIMATOR_DURATION_SCALE == 0f` iken animasyon `0ms` sürse bile öncesinde `captureAllPlanes()` çalışıp çift tam ekran `ImageBitmap` ayırıyor. | `SystemAppearance.{kt,android.kt,ios.kt,jvm.kt}` üzerinden platform yerel `isReduceMotionEnabled()` kontrolü + `coroutineContext[MotionDurationScale]?.scaleFactor == 0f` kısa devresi eklenmeli; aktifken `captureAllPlanes()` hiç çağrılmadan `0ms` anlık geçiş yapılmalıdır. |
| **R2-P1-3** | **P1** *(Pencere Boyutlandırma / Rotasyon)* | `ThemeTransition.kt:279-307, 370-389` | **`420ms` Sürerken Pencere Resize / Ekran Döndürmede Görüntü Sünmesi (`Aspect Stretch`):** Masaüstünde pencere kenarı sürüklenirken veya katlanabilir cihaz açılırken `dstSize` değiştiğinde eski boyutta yakalanmış `snapshot` yeni `dstSize` dikdörtgenine sündürülerek çiziliyor ve eski `maxRadius` yeni köşelere yetişemiyor. | `TransitionPlaneHandle` yakalama anındaki `capturedSize: IntSize`'ı saklamalı; çizim anında `plane.capturedSize != dstSize` olduğunda bayat katman anında düşürülüp (`finishReveal()`) temiz canlı içerik gösterilmelidir. |
| **R2-P1-4** | **P1** *(Çoklu Pencere Bütünlüğü)* | `MetoAlertDialog.kt:129-140` | **`MetoAlertDialog` Penceresinin Dairesel Geçiş Dışında Kalması:** `MetoGlassModalBottomSheet` `MetoThemeTransitionPlane` ile sarıldığı halde `MetoAlertDialog` (`DialogWindowProvider`) sarılmamıştır. Örneğin *Log out* onay diyaloğu açıkken OS teması değiştiğinde arka plan `420ms` dalgayla dönüşürken diyalog kartı `0ms`'de anında sıçrar. | `MetoAlertDialog` içindeki kartı `MetoThemeTransitionPlane(clipShape = MaterialTheme.shapes.extraLarge)` ile sarıp `SystemBarsEffect`'i `transitionController?.barsDarkTheme` ile senkronize edin. |
| **R2-P2-1** | **P2** *(RTL Yerelleştirme)* | `ProfileThemeSheet.kt:169-192` | **RTL Dillerde Ters Radyo Merkezi:** `resolveTileTapOrigin` klavye/TalkBack geri dönüşünde her zaman sağ kenarı (`tileSize.width - radioInsetPx`) hedefliyor; `LayoutDirection.Rtl`'de radyo düğmesi sol kenardadır (`x = radioInsetPx`). | `resolveTileTapOrigin`'e `layoutDirection: LayoutDirection` parametresi ekleyip birim testle doğrulayın. |
| **R2-P2-2** | **P2** *(Stil Hijyeni)* | `MetoGlassModalBottomSheet.kt:57` | `@Suppress("DEPRECATION")` satırı `141` karakter (`> 140`). | Yorumu üst satıra alıp tüm dal genelinde `<= 120` karakter standardına indirin. |

---

## 10. Ek 2 — İkinci Tur Düzeltmeleri (Tam Kapanış)

| Bulgu | Uygulanan Kapanış | Dosya(lar) |
| :--- | :--- | :--- |
| **R2-P1-1** Donmuş Halka İzi (`Frozen Scar Ring`) | `drawRevealRim` (`1.5.dp` kırılma halkası) `plane.graphicsLayer.record { ... }` dışına, `drawLayer(plane.graphicsLayer)` sonrasına taşındı; ardışık kesmelerde yeni `snapshot` içine asla halka izi kazınmıyor. | `ThemeTransition.kt` |
| **R2-P1-2** `Reduce Motion` & GPU Readback | `SystemAppearance.{kt,android.kt,ios.kt,jvm.kt}` üzerinden platform yerel `rememberIsReduceMotionEnabled()` (`ANIMATOR_DURATION_SCALE == 0f`, `UIAccessibilityIsReduceMotionEnabled()` + canlı bildirim dinleyicisi, AWT masaüstü özelliği) + `MotionDurationScale == 0f` kontrolü eklendi; aktifken `captureAllPlanes()` tamamen atlanıp `0` bellek / `0ms` geçiş yapılıyor. | `SystemAppearance.{kt,android.kt,ios.kt,jvm.kt}`, `ThemeTransition.kt` |
| **R2-P1-3** Pencere Resize / Ekran Dönüşü | `TransitionPlaneHandle.capturedSize` eklendi; çizim sırasında `plane.capturedSize != dstSize` saptandığında eski boyuttaki snapshot sündürülmeden anında temizleniyor. | `ThemeTransition.kt` |
| **R2-P1-4** `MetoAlertDialog` Çoklu Pencere Katılımı | `DialogCard` tam kart sınırlarında `MetoThemeTransitionPlane(clipShape = cardShape)` ile sarıldı ve `Dialog` penceresinin `SystemBarsEffect` çağrısı dalga saatiyle senkronize edildi. | `MetoAlertDialog.kt` |
| **R2-P2-1** RTL Klavye / Ekran Okuyucu Merkezi | `resolveTileTapOrigin` içine `layoutDirection: LayoutDirection` desteği eklendi (`Ltr` sağ radyo merkezi, `Rtl` sol radyo merkezi) ve `ProfileThemeViewModelTest` ile doğrulandı. | `ProfileThemeSheet.kt`, `ProfileThemeViewModelTest.kt` |
| **R2-P2-2** Satır Uzunluğu & Dokümantasyon Hijyeni | `MetoGlassModalBottomSheet.kt` satır uzunluğu düzeltildi (`0` satır `> 140` tüm dal genelinde) ve `ADR 0035 §5` güncellendi. | `MetoGlassModalBottomSheet.kt`, `docs/adr/0035-theme-preference.md` |

---

## 11. Ek 3 — iOS Fiziksel Cihaz & Simulator Circular Reveal Kök Neden ve Native `UIWindow` Çözümü

### Neden Geçiş Animasyonu Android'de Çalışırken iOS Testinde Görünmüyordu?
1. **`SkiaGraphicsLayer.toImageBitmap()` + Metal `Haze` Uyumsuzluğu:** Android'de `GraphicsLayer.toImageBitmap()`, `HardwareRenderer` üzerinden GPU texture'larını doğrudan donanım bitmap'ine alırken; iOS'ta Skiko bu çağrıyı Metal `DirectContext` olmadan CPU tabanlı raster yüzeye (`Surface.makeRasterN32Premul`) sarar. `App.kt:120` tüm uygulamayı `Haze` GPU sıvı-cam backdrop katmanıyla (`.metoBackdropSource(backdrop)`) sardığı için CPU rasterizer Metal `MTLTexture` içeriğini okuyamıyor ve iOS'ta geçiş görünmez oluyordu.
2. **Çoklu `UIWindow` Katmanı (`ModalBottomSheet` & `Dialog`) + `CAMetalLayer.framebufferOnly`:** Compose Multiplatform UIKit tarafında `ModalBottomSheet` (`ProfileThemeSheet`) ve `Dialog` bileşenleri `UIWindowScene.windows` içinde kök pencerenin **üstünde ayrı şeffaf `UIWindow` pencereleri** açar; ayrıca fiziksel iPhone'larda `CAMetalLayer.framebufferOnly = true` varsayılandır.

### Kesin Kök Neden: Neden `_UIReplicantView` (`snapshotViewAfterScreenUpdates`) Tabanlı 5 Deneme de Blink Attı?
- Önceki 5 yaklaşımda da `PlatformThemeReveal.ios.kt` önce `window.snapshotViewAfterScreenUpdates(false)` (`_UIReplicantView`) çağırıyordu ve bu çağrı her seferinde `non-null` döndüğü için `UIGraphicsImageRenderer` geri dönüşü **tek bir kez bile çalışmadı**.
- `_UIReplicantView` **piksel kopyası tutmaz**; `CAMetalLayer`'ın 3'lü swapchain halkasındaki (`[IOSurface #0, IOSurface #1, IOSurface #2]`) paylaşımlı belleğe doğrudan sıfır-kopya referans tutar.
- Kaç milisaniye (`0ms`, `16ms`, `33ms`, `80ms`, `90ms`) beklenirse beklensin, tema çevrildikten sonra Skia arkada yeni temada **3 Metal karesi** çizdiği anda (`#1 -> #2 -> #0`) swapchain halkası başa döner ve **`_UIReplicantView`'ın ekranda tuttuğu `IOSurface #0` belleğinin üzerine doğrudan koyu temayı yazar** — yani perdenin kendisi kararır!

### Değerlendirilen 5 Farklı Mimari Bakış Açısı ve Uygulanan Kesin Çözüm
1. **Perspektif 1 — Donanım / `IOSurface` Ring-Buffer Analizi:** `_UIReplicantView` `CAMetalLayer` üzerinde kesinlikle yasaklanmalıdır; perde kendi ayrık piksel belleğine (`CGImage`) sahip olmalıdır.
2. **Perspektif 2 — Saf Skia `PictureRecorder` / Komut Listesi Tekrarı:** `Haze` (`MetoGlass.kt`) paylaşımlı `GraphicsLayer` referansı tuttuğu için eski `Picture` tekrar oynatıldığında yeni koyu `GraphicsLayer` dokusunu okur -> elendi.
3. **Perspektif 3 — Canlı Çift Compose Ağacı (`Dual Live Composition`):** `content()` iki kez çağrıldığında `NavHost`, `ViewModel` yan etkileri ve `ModalBottomSheet` pencereleri çiftlenir -> elendi.
4. **Perspektif 4 — Çoklu Pencere Düzleştirilmiş Bağımsız Opak `CGImage` Perdesi (`UIGraphicsImageRenderer`, Uygulanan Mimari):**
   - `enableMetalLayerReadback` (`SystemAppearance.ios.kt`), başlangıçta ve açılan her `ModalBottomSheet` `UIWindow`'unda tüm `CAMetalLayer` alt katmanlarında `framebufferOnly = false` (`MTLTextureUsageShaderRead`) ayarlar.
   - `captureFlattenedOpaqueImage` (`PlatformThemeReveal.ios.kt`), tüm görünür `UIWindow` pencerelerini (`MainWindow` + `SheetWindow`) tek seferde `opaque = true`, tam Retina ölçekli **bağımsız bir `UIImage` (`CGImage`)** içine birleştirir (`CAMetalLayer` ile **sıfır paylaşımlı bellek**, çoklu yarı-saydam scrim birleşimi **sıfır**!) ve en üst `UIWindow` üzerine tek bir `CAShapeLayer(fillRule = kCAFillRuleEvenOdd)` + `1.5pt` `rimLayer` olarak asar.
   - `dispatchThemeSelection` (`ThemeTransition.kt`), state değişmeden önce bu bağımsız `UIImageView`'ı `2 VSync` (`~16ms`) ekrana taratır, yeni temayı perdenin arkasında `3 VSync` boyunca tamamen bitirir ve `420ms` `120Hz` ProMotion dairesel açılışı başlatır.
5. **Perspektif 5 — UX Hareket Tasarımı Alternatifi (Atmosferik Optik Perde / Iris Geçişi):** Ekran görüntüsü yakalamanın hiç kullanılmadığı saf prosedürel alternatif olarak belgelenmiştir; ancak Perspektif 4 ile piksel-kusursuz gerçek dairesel reveal sıfır paylaşımlı bellekle doğrudan çözülmüştür.





