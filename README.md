# 📡 Terminal Bul

**Terminal gözden kaybolduğunda Windows panelinden yerel ağı tara. Cihazı seç, alarmı çaldır ve sesi takip et.**

Terminal Bul, **Android 8.0 ve üzeri** telefonları ve el terminallerini aynı yerel ağda bulur. Windows panelinde cihazların adını, IP adresini, pilini ve son görülme saatini görebilirsin. Point Mobile PM84 de hedeflenen el terminallerinden biri.

## ⬇️ İndir · 0.7 Pilot

| Cihaz | Doğrudan indirme |
| --- | --- |
| **Android telefon veya el terminali** · Android 8.0+ | [📱 Android APK’yı indir](https://github.com/heroof123/terminal-bul/releases/download/v0.7/TerminalBul-0.7-pilot-debug.apk) |
| **Yönetici bilgisayarı** · Windows 10/11 | [🖥️ Windows panelini indir](https://github.com/heroof123/terminal-bul/releases/download/v0.7/TerminalBul-Windows-0.7.exe) |

[Sürüm notlarını aç](https://github.com/heroof123/terminal-bul/releases/tag/v0.7) · [Terminal kamerasıyla QR kodunu okut](https://terminal-bul-06-indir.heroof123.chatgpt.site/#android-qr)

## Windows panelinden neler yapabilirsin?

- **Cihaz bul.** Yerel ağa bağlı terminalleri keşfet, gerekirse IP adresiyle ara.
- **Alarm çaldır.** Bir terminali seç veya çevrimiçi cihazları topluca çaldır. Cihazın onayını kendi satırında gör.
- **Süreli yetki ver.** Seçili terminale Windows panelinden alarm gönderme yetkisi ata. Terminal atamayı ağ üzerinden alır.
- **Depoyu düzenle.** Cihazlara raf veya istasyon adı ekle ve en son ne zaman görüldüklerini takip et.

Cihaz keşfi ve alarm aynı yerel ağda çalışır. Android uygulaması Java ile yazılmıştır ve üçüncü taraf çalışma zamanı kütüphanesi kullanmaz. Şirket BT onayıyla yalnızca yetkili cihazlarda kullanılmalıdır.

## APK oluşturma (Windows / Android Studio)
1. Android Studio'da bu klasörü (settings.gradle bulunan kök) Open ile aç.
2. SDK Manager ile Android SDK Platform 36 ve ilgili Build Tools'u kur. Gradle JDK 17 veya Android Studio'nun uyumlu gömülü JDK'sını seç.
3. Android Gradle Plugin 8.13.0 için Gradle 8.14.3 kullan. Projede wrapper yok. IDE'de yerel Gradle dağıtımını seç veya kökte `gradle assembleDebug` çalıştır.
4. Android Studio Build menüsünden APK oluştur.
5. Çıktı: `app/build/outputs/apk/debug/app-debug.apk`. BT onayıyla iki terminale yükle. Debug APK yalnızca pilot içindir.

## İlk kurulum
- İki cihazda farklı terminal adı, aynı rastgele ve gizli grup anahtarı (en az 9 karakter) gir. Anahtarı başka çalışanlarla paylaşma; yalnızca yetkili kullanıcılarla paylaş.
- Kaydet ve aramayı başlat. Bildirim iznini ver. Pil optimizasyonunda Terminal Bul'u BT onayıyla kısıtlanmamış olarak ayarla. **Alarm sesi** menüsünden tonu 3 saniye deneyebilir ve telefonun alarm ses düzeyine gidebilirsin.
- Cihaz başına kurulum bir kez yapılır. Arama açıkken ana ekrana dönüldüğünde, başka uygulama kullanılırken veya uygulama son kullanılanlardan çıkarıldığında servis arka planda çalışmaya devam eder. Android açılışını tamamladığında ve APK güncellendiğinde kayıtlı ayarlarla otomatik başlatılır. **Aramayı kapat** seçimi otomatik başlangıcı kapatır. MIUI cihazlarda başlangıç engellenirse sistemin Otomatik başlatma ayarından yalnız Terminal Bul için izin ver.
- Aynı Wi-Fi IPv4 alt ağında cihazlar otomatik keşfedilir. Keşif çalışmazsa diğer cihazın Ayarlar > Telefon hakkında bölümündeki IP'yi manuel gir. Bu yöntem de ağ izolasyonunu aşmaz.
- Geçerli imzalı komut gelince hedefte alarm ve varsa titreşim başlar, 60 saniye sonra durur. Hedefteki bildirim veya uygulama üzerinden erken susturulabilir.

## Windows paneli

- `TerminalBul-Windows.exe` dosyasını aç. Telefonla aynı yerel IPv4 alt ağında olan Ethernet veya Wi-Fi adaptörünü seç. Telefonların Wi-Fi, bilgisayarın Ethernet kullanması mümkündür.
- Alarm yetkisini devreye almak için Windows panelini ve yetki verilecek Android cihazları 0.7 veya üzeri sürüme güncelle. Windows paneline cihazlarda kullanılan grup anahtarını bir kez girip **Bağlan**'a bas. Windows anahtarı bu kullanıcı hesabı için şifreli saklar.
- Panel cihazın adını, IP adresini, pilini, çevrimiçi durumunu ve son görülme saatini gösterir. **Bölgeyi düzenle** ile raf veya istasyon adı eklenebilir. Bu bilgi bu bilgisayarda saklanır. Bölge adı elle girilir.
- **Alarm çaldır** seçili terminale bir istek gönderir. Sonuç sütunu, hedef cihazdan yalnızca doğru isteğe ait onay gelirse alarmın başladığını gösterir.
- **Çevrimiçileri çaldır**, onaydan sonra uygun durumdaki çevrimiçi terminallere alarm gönderir. Sonuçları cihazların satırlarından ayrı ayrı takip edebilirsin.
- Panel daha önce doğrulanan cihazların son IPv4 adreslerini kaydeder ve yayınla güncellenmeyen cihazları bu adreslerden otomatik sorgular. Yeni cihazlar ağ yayınıyla keşfedilir. **IP ile ara**, ilk keşif gerekirse kullanılabilir. Misafir ağı, istemci izolasyonu ve VLAN yapılandırması erişimi engelleyebilir.

Windows 10/11'de kullanılan .NET Framework C# derleyicisi ile `windows/PanelProtocol.cs`, `windows/TerminalPanel.cs` ve `windows/AlarmAuthority.cs` dosyaları birlikte derlenir. `csc.exe` komutuna `/target:winexe /codepage:65001 /r:System.Windows.Forms.dll /r:System.Drawing.dll /r:System.Security.dll /r:System.Xml.Linq.dll` seçeneklerini ve EXE çıkış yolunu ekle.

## Alarm yetkisini ayarlama

1. Windows panelinde grup anahtarını gir, bağlan ve **Panel tanıtma kodu**’nu aç. Yeni bir Android terminal ilk kurulurken bu kodu bir kez gir. 0.6’da aynı Windows profiliyle eşleşmiş terminallerde kayıtlı eşleştirme güncellemeden sonra çalışmaya devam eder.
2. Terminali kaydet ve aramayı başlat. Windows paneli cihazı bulduğunda eşleştirmeyi ağ üzerinden tamamlar. Yayın keşfi çalışmıyorsa Windows panelindeki **IP ile ara** alanına terminalin mevcut IP adresini gir.
3. Windows panelinde çevrimiçi terminali seç, **Yetki ver** düğmesine bas ve süreyi seçip **Yetki ata**’ya tıkla. İmzalı yetki yerel ağ üzerinden terminale gönderilir. Panel ancak terminal yetkiyi kaydedip imzalı onay gönderdiğinde **Alarm yetkisi etkin** yazar.
4. Yetki ilgili cihaz kimliği, cihaza özel anahtar, atandığı yerel IPv4 adresi ve süreyle sınırlıdır. IP değişirse panelden yeniden ata. Süre 1–90 gün arasında seçilebilir ve varsayılanı 30 gündür. Atama ve alarm işlemleri Windows profilindeki `AlarmAudit.tsv` dosyasına yazılır.

## Pilot doğrulama
- İki cihaz açıkken otomatik keşif, IP ile arama, yanlış grup anahtarı, alarm ve erken durdurma testleri.
- Mal toplama uygulaması öndeyken ve ekran kapalıyken 1, 10, 30 ve 60 dakika sonra alarmı dene. Cihaz şarjdan ayrılmış ve sabit olmalı. Derin uykuda cihazın ağ erişimi kesilebilir; kesin çalışacağı varsayılmamalı.
- Wi-Fi kapat/aç, erişim noktası değişimi, IP değişimi, cihazı yeniden başlatma, uygulama güncelleme ve servisi bilerek kapatmayı test et. Android zorla durdurma/işletim sistemi politikaları arka plan çalışmasını engelleyebilir.
- Alarm sesi sessiz/DND ve depo ortamında test edilmeli. Kod ses seviyesini zorla değiştirmez, Android alarm ses düzeyine ve politikalarına uyar.
- Barkod okutma, ağ trafiği, vardiya pil tüketimi ve mevcut mal toplama yazılımıyla etkileşim test edilmeli.

## Teknik notlar / sınırlamalar
- UDP 38484, IPv4 alt ağı yayın ve tekil gönderim. Wi-Fi ağına bağlanır; VLAN'lar arası yönlendirme veya ağ izolasyonunu aşma yok. Port BT tarafından onaylanmalıdır. mDNS kullanılmıyor. Otomatik keşif yaklaşık 12 saniyede bir yayın ve cihaz başına yanıt üretir; çok cihazlı dağıtım için önce yük testi ve keşif optimizasyonu gerekir.
- HMAC-SHA256 grup trafiğini doğrular. Alarm yetkisi, hedef cihaz kimliği, zaman ve tek kullanımlık istek kimliğini kapsayan RSA imzasıyla ayrıca doğrulanır. Geçerli istek kimliği Android tarafında kısa süre saklanır ve süreç yeniden başlasa da aynı komut tekrar çalıştırılmaz. Ağ trafiği şifrelenmez. Cihaz saatleri yaklaşık aynı olmalı.
- Foreground service, Wi-Fi/multicast lock, boot receiver, alarm sırasında kısa wake lock. Bu yapı derin uyku modunda ağ erişimini garanti etmez. Pil maliyeti gerçek cihazda ölçülmelidir.
- Kamera, mikrofon, konum, kullanıcı takibi, dış sunucu, barkod uygulaması entegrasyonu yok. Fiziksel konum göstermez. Cihaz kapalıysa veya Wi-Fi bağlantısı kesildiyse uzaktan alarm çalmaz. Çevrimdışı cihaz listesi yalnızca servis açık kaldığı sürece tutulur; kalıcı geçmiş yok.
- APK’nın minimum kurulum sürümü Android 8.0 (API 26), hedef sürümü Android 16’dır (API 36). PM84 / Android 13 saha doğrulaması pilot kapsamında takip edilir.
- Yerel ağ keşfi, alarm ve derin uyku davranışı için yukarıdaki pilot doğrulamasını uygulayın.

## Protokol testi
JDK ile kökten: `javac -d out app/src/main/java/com/terminalfinder/local/Wire.java tests/WireTest.java` ardından `java -cp out com.terminalfinder.local.WireTest`.

## İndirme sayfası

Yayımdaki Android APK ve Windows EXE için [Terminal Bul indirme sayfasını](https://terminal-bul-06-indir.heroof123.chatgpt.site/) aç. Sayfanın HTML, CSS ve QR görseli `download-site/dist/` altında. Yerel bir kopyada indirme bağlantılarını çalıştırmak için derlediğin paketleri sayfadaki dosya adlarıyla `download-site/dist/downloads/` dizinine yerleştir.
