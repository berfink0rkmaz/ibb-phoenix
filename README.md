# ibb-phoenix

`ibb-phoenix`, kaynak kodu kaybolmuş Java projelerini yeniden düzenlenebilir hale
getirmek için yazılmış bir araçtır. Elindeki derlenmiş JAR dosyasını analiz eder,
içindeki sınıfları Java kaynak koduna geri çevirir (decompile) ve kurumun JFrog
Artifactory deposundan bağımlılık çeken, IntelliJ'de açılabilen bir Maven projesi
üretir. Sonunda projeyi derler ve ne kadarının başarılı olduğunu dürüstçe raporlar.

> **Önemli sınır:** Araç özgün kaynak kodun birebir kopyasını üretemez. Yorumlar ve
> bazı özgün isimler geri gelmez. Bu bir "kayıp kaynak kurtarma sihirbazı" değil,
> bir **analiz ve yeniden başlangıç aracıdır**. Neyin elle düzeltilmesi gerektiğini
> her çalıştırmada `summary-report.md` dosyasında yazar.

## İçindekiler

1. [Hızlı başlangıç](#hızlı-başlangıç)
2. [Gereksinimler](#gereksinimler)
3. [Kullanım: komut satırı](#kullanım-komut-satırı)
4. [Kullanım: REST API](#kullanım-rest-api)
5. [Kullanım: web stüdyosu](#kullanım-web-stüdyosu)
6. [Üretilen proje ve raporlar](#üretilen-proje-ve-raporlar)
7. [Artifactory ve settings.xml](#artifactory-ve-settingsxml)
8. [Ayarlar](#ayarlar)
9. [Neler yapabilir](#neler-yapabilir)
10. [Neler yapamaz](#neler-yapamaz)
11. [Sorun giderme](#sorun-giderme)
12. [Geliştiriciler için](#geliştiriciler-için)

## Hızlı başlangıç

Proje kök klasöründe (bu README'nin olduğu yer):

```bash
# 1. Aracı derle (testler de çalışır)
mvn package

# 2. Örnek JAR'dan proje üret
./bin/ibb-phoenix fixtures/boot/fixture-simple.jar --output /tmp/ilk-deneme

# 3. Sonucu oku
cat /tmp/ilk-deneme/summary-report.md
```

Terminalde şuna benzer bir çıktı görürsün:

```text
Project: /tmp/ilk-deneme
Build status: SUCCESS
Compiled classes: 6/6
Summary report: /tmp/ilk-deneme/summary-report.md
```

`Compiled classes`, derleme hatası olmayan sınıf sayısını ve JAR'daki toplam sınıf
sayısını gösterir. Ayrıntısı [Üretilen proje ve raporlar](#üretilen-proje-ve-raporlar)
bölümünde.

> Kurum ağında değilsen 2. adımın sonuna
> `--phoenix.artifactory.base-url=https://repo.maven.apache.org/maven2` ekle.
> Nedeni [Artifactory ve settings.xml](#artifactory-ve-settingsxml) bölümünde.

Üretilen `/tmp/ilk-deneme` klasörünü IntelliJ IDEA'da **File → Open** ile açabilirsin.

Aynı işi tarayıcıdan yapmak için sunucuyu başlat ve `http://localhost:8080` adresini aç:

```bash
./bin/ibb-phoenix --phoenix.mode=server
```

Ayrıntısı [Kullanım: web stüdyosu](#kullanım-web-stüdyosu) bölümünde.

## Gereksinimler

- **Java 21 veya üzeri** (`java -version` ile kontrol et)
- **Maven 3.6.3 veya üzeri**, `PATH` üzerinde (`mvn -v` ile kontrol et).
  Araç, ürettiği projeyi derlemek için de Maven'ı kullanır.
- **Derleme için JDK'lar (önerilir):** Araç kurtarılan projeyi, pom'unun istediği Java sürümünün
  JDK'sıyla derler. Bunun için JDK'ların bulunduğu klasör `phoenix.jdks.dir` ile verilir
  (bkz. [Derleme JDK'sı nasıl seçilir](#derleme-jdksı-nasıl-seçilir)). Verilmezse aracın kendi JDK'sı kullanılır.
- **Sunucunun dil ayarı UTF-8 olmalı (Java Yükseltme'de zip yükleme için).** Java, dosya
  adlarını diske program başlarken işletim sisteminden aldığı kodlamayla yazar; bu çalışırken
  değiştirilemez. Sunucu bugün bir Mac'tir ve macOS her zaman UTF-8 kullanır, bu yüzden Türkçe
  dosya adları (ş, ğ, İ...) sorunsuz açılır. **Sunucu değişirse:** dil ayarı UTF-8 olmayan bir
  Linux makinede (ör. `LANG=C`) Türkçe adlı dosya içeren zip'ler `Malformed input or input
  contains unmappable characters` hatasıyla reddedilir. Sunucuyu orada `LANG=tr_TR.UTF-8` (ya da
  `LANG=C.UTF-8`) ile başlatın. Zip'teki adların okunması (UTF-8, olmazsa Windows'un CP857'si)
  bundan bağımsızdır; ayrıntısı `ProjectArchiveImporter` sınıfının yorumundadır.
  `application.properties` içinde sunucu makinesi için ayarlıdır (`~/Library/Java/JavaVirtualMachines`);
  **sunucu başka bir makineye taşınırsa bu yol o makineye göre değiştirilmelidir.**
- **Java 8 veya sonrasıyla derlenmiş JAR'lar.** Araç bu sürümler için tasarlandı;
  daha eski JAR'lar için [Neler yapamaz](#neler-yapamaz) bölümüne bak.
- **Kurum ağı veya VPN**: Varsayılan Artifactory adresi
  (`http://sdlc2:8282/artifactory/repo`) yalnızca kurum içinden erişilebilir.

## Kullanım: komut satırı

### Kurulum

```bash
mvn package
```

Bu komut `target/ibb-phoenix.jar` dosyasını üretir. `bin/` klasöründeki betikler
yalnızca bu dosyayı `java -jar` ile çalıştırır; bu yüzden önce `mvn package` gerekir.

Komutu her yerden `ibb-phoenix` diye çalıştırmak istersen `bin/` klasörünü `PATH`'e ekle:

```bash
# macOS / Linux
export PATH="$PWD/bin:$PATH"
```

```bat
:: Windows (cmd)
set PATH=%CD%\bin;%PATH%
```

### Çalıştırma

```bash
ibb-phoenix <input.jar> --output <klasör>
ibb-phoenix --help
```

- `<input.jar>`: Kaynağı geri kazanılacak JAR dosyası.
- `--output <klasör>`: Projenin yazılacağı klasör. **Boş olmalı** ya da hiç olmamalı;
  araç var olan dosyaların üzerine yazmaz.

Ayarlar `--ad=değer` biçiminde eklenir (eşittir işareti zorunlu):

```bash
ibb-phoenix app.jar --output ./app-proje --phoenix.decompiler=vineflower
```

Kullanılabilecek ayarların listesi [Ayarlar](#ayarlar) bölümünde.

### Ne yapar?

Tek komut sırasıyla şunları yapar:

1. JAR'ı analiz eder (sınıflar, Java sürümü, kullanılan kütüphaneler).
2. Kütüphaneleri Artifactory'de arar.
3. Sınıfları Java kaynak koduna çevirir (`src/main/java`).
4. Kaynak dosyaları kopyalar (`src/main/resources`).
5. `settings.xml`, `pom.xml` ve README yazar. JAR'da orijinal `pom.xml` varsa
   esas o alınır (bkz. [pom.xml nasıl oluşur](#pomxml-nasıl-oluşur)).
6. Projede `mvn clean compile` çalıştırır.
7. `analysis-report.json` ve `summary-report.md` raporlarını yazar.

### Çıkış kodları

| Kod | Anlamı |
|---|---|
| `0` | Proje üretildi ve derlendi. |
| `1` | Proje üretildi ama derlenemedi, ya da üretim sırasında hata oldu. Hata terminale yazılır. |
| `2` | Komut satırı argümanları hatalı (örneğin `--output` eksik). |

## Kullanım: REST API

Araç bir web sunucusu olarak da çalışabilir. Sunucuyu başlatmak için:

```bash
mvn package
./bin/ibb-phoenix --phoenix.mode=server
```

Sunucu `8080` portunda açılır (`--server.port=9090` ile değiştirilebilir) ve
`Ctrl+C` ile durdurulur. Aşağıdaki komutları **ikinci bir terminal penceresinde**
çalıştır.

### `POST /analyze`: JAR analizi

JAR, `file` adlı form alanında gönderilir. Cevap, JSON analiz raporudur (üretilen
projedeki `analysis-report.json` ile aynı yapı):

```bash
curl -F "file=@fixtures/boot/fixture-simple.jar" http://localhost:8080/analyze
```

### `POST /convert`: Proje üretme

JAR yine `file` alanında gönderilir. Araç komut satırıyla aynı akışı çalıştırır ve
üretilen projeyi zip olarak döner:

```bash
curl -F "file=@fixtures/boot/fixture-simple.jar" -OJ http://localhost:8080/convert
unzip fixture-simple-project.zip
```

- `-OJ`, zip'i sunucunun verdiği adla kaydeder (`fixture-simple-project.zip`).
- Zip tek bir klasöre açılır (`fixture-simple/`). Maven'ın `target/` klasörü zip'e
  konmaz; açtıktan sonra `mvn clean compile` ile yeniden üretilebilir.
- **Derleme başarısız olsa da zip döner.** Ne yapılması gerektiği zip içindeki
  `summary-report.md` dosyasında yazar.
- Derleme sonucu cevap başlıklarında da vardır. Görmek için `-D -` ekle
  (`-i` seçeneği `-J` ile birlikte kullanılamaz):

```bash
curl -D - -F "file=@fixtures/boot/fixture-simple.jar" -OJ http://localhost:8080/convert
```

```text
X-Phoenix-Build-Status: SUCCESS
X-Phoenix-Compiled-Classes: 6/6
```

`X-Phoenix-Build-Status` derleme sonucudur (`SUCCESS`, `FAILED`, `TIMED_OUT` veya
`START_FAILED`). `X-Phoenix-Compiled-Classes` ise komut satırındaki
`Compiled classes` ile aynı sayıdır: derleme hatası olmayan sınıflar / toplam sınıf.

`/convert` gerçek bir Maven derlemesi çalıştırdığı için cevap birkaç saniyeden
birkaç dakikaya kadar sürebilir.

### Hata cevapları

İki uç nokta da hata durumunda `{"error": "..."}` biçiminde JSON döner:

| Durum | HTTP kodu |
|---|---|
| `file` alanı yok, dosya boş veya geçerli bir JAR değil | `400` |
| Dosya 200 MB sınırını aşıyor | `413` |
| Analiz veya proje üretimi sırasında beklenmeyen hata | `500` |

Yüklenen dosyalar geçici bir klasöre yazılır ve iş bitince silinir.

## Kullanım: web stüdyosu

Sunucu modunda (`--phoenix.mode=server`) `http://localhost:8080` adresinde bir web
arayüzü de açılır. Arayüz Thymeleaf ile yazılmıştır. Bütün CSS, JavaScript ve kod
renklendirme dosyaları (`highlight.js`) uygulamanın içindedir; sayfa internetten
hiçbir şey indirmez, kurum ağında internetsiz çalışır.

```bash
mvn package
./bin/ibb-phoenix --phoenix.mode=server
# ya da: java -jar target/ibb-phoenix.jar --phoenix.mode=server
```

> Kurum ağı dışında denerken sona
> `--phoenix.artifactory.base-url=https://repo.maven.apache.org/maven2` ekle.

### Üst bar

- **Koyu / açık tema** düğmesi. Seçim tarayıcıda saklanır.
- **Artifactory rozeti**: Sayfa açıldıktan sonra depoya küçük bir istek atılır ve
  sonuç (erişilebilir mi, kaç ms) rozette gösterilir. Depo yavaşsa sayfa beklemez.
- **JAR Kurtarma / Java Yükseltme** düğmeleri iki modül arasında geçiş yapar
  (ana sayfa ve `/upgrade`).
- **Komut paleti (Ctrl+K, Mac'te ⌘K):** Üst bardaki arama kutusuna tıklayarak da açılır.
  Stüdyoda projenin sınıflarını ve dosyalarını, sekmeleri, rapor/ZIP indirmeyi ve tema
  değiştirmeyi bulur; ana sayfada son projeleri listeler. ↑ ↓ ile seçilir, Enter ile
  açılır, Esc ile kapanır.
- "Geçmiş" düğmesi henüz pasiftir; son projeler ana sayfada ve komut paletinde görünür.

### JAR yükleme ve canlı ilerleme

1. JAR dosyasını sürükleyip bırak ya da "Dosya seç" ile seç. Yalnızca `.jar` kabul edilir.
2. Profil seç:
   - **Tam Kurtarma & Maven Derlemesi**: analiz, decompile, proje üretimi, derleme ve rapor.
   - **Hızlı Röntgen**: yalnızca arşiv ve bytecode analizi; proje üretilmez.
3. Decompiler motorunu seç (CFR veya Vineflower) ve başlat.

İlerleme penceresi 6 aşamayı (Arşiv, Analiz, Decompile, Proje, Derleme, Rapor) canlı
gösterir. Bilgiler sunucudan Server-Sent Events ile gelir. Üstte arşiv tipi (Spring Boot
Fat-JAR / Standart JAR), uygulama sınıfı sayısı, ayıklanan Spring Boot yükleyici sınıfı
sayısı ve geçen süre görünür. Alttaki konsolda `mvn -B clean compile` çıktısı satır satır
akar. Pencere sağ alt köşesinden büyütülebilir veya tam ekran yapılabilir.

"Son 1 saat" kartı biten ve süren işleri listeler. İşler sunucunun belleğinde tutulur;
her iş 1 saat sonra klasörüyle birlikte silinir (`phoenix.web.job-retention`). Sunucu
yeniden başlatılınca liste boşalır. Aynı anda en fazla 2 iş çalışır, fazlası sırada
bekler (`phoenix.web.max-parallel-jobs`).

### Stüdyo: başarı karnesi ve indirme

Biten bir işte "Stüdyoda Aç →" düğmesi `/studio/{id}` sayfasını açar. Üstte 3 kart vardır:

| Kart | Gösterdiği |
|---|---|
| Derleme | Dairesel halka: derlenen sınıf yüzdesi ve `41/43 sınıf derlendi` gibi sayılar. |
| Java sürümü | En çok kullanılan bytecode sürümü, sürüm başına sınıf sayısı ve `pom.xml` hedefi. |
| Tespit edilen teknolojiler | Uygulama kodunun kullandığı framework aileleri. |

Kartlardaki sayılar `summary-report.md` ile aynı kaynaktan gelir. **Rapor (.md)** düğmesi
bu raporu, **ZIP İndir** düğmesi üretilen projeyi (`target/` hariç) indirir. Hızlı
röntgen işlerinde proje olmadığı için bu iki düğme ve kod sekmeleri görünmez.

### Sekme 1: Kod Stüdyosu

- **Proje ağacı (solda):** Dosya arama kutusu, tek alt klasörlü paketleri tek satırda
  birleştiren **Kompakt Paket** anahtarı ve yalnızca sorunlu dosyaları gösteren
  **Sadece Hatalılar** filtresi. Kırmızı sayı derleme hatası, turuncu sayı decompile
  uyarısı sayısıdır. `target/` klasörü gösterilmez.
- **Kod editörü (ortada):** Tıklanan dosya editörde yeni bir sekmede açılır; birden çok
  dosya yan yana açılabilir. Dosyaya sağ tıklayıp "Yeni sekmede aç" (veya Cmd/Ctrl+tık)
  denirse tarayıcının yeni sekmesinde açılır. `.java` dosyalarında **Metoda atla** menüsü
  sınıf ve metotları listeler. **⛶** düğmesi editörü tam ekran yapar (Windows'ta F11 de
  çalışır; Mac'te F11 sistem kısayolu olduğu için düğmeyi kullan). 2 MB'tan büyük ve
  ikili (binary) dosyalar açılmaz.
- **Satır içi derleme hataları:** javac hatası olan satır kırmızı işaretlenir, hata
  mesajı satırın hemen altında kutu içinde gösterilir.
- **Nerede Kullanılmış? (sağda):** Açık `.java` dosyasındaki sınıfın diğer dosyalardaki
  kullanımları **IMPORT**, **ALAN ENJEKSİYONU** ve **METOT ÇAĞRISI** olarak gruplanır.
  Bir kullanıma tıklanınca o dosya ilgili satırda açılır; sayfa kaymaz. Arama tam bir
  Java ayrıştırıcısı değildir: satır satır desen eşleştirir, yorumları ve metin
  sabitlerini atlar. `import paket.*` kullanan nadir durumlarda aynı adlı başka bir
  sınıfı da sayabilir.

### Sekme 2: CFR ↔ Vineflower

- Sekme ilk açıldığında, işte seçilmeyen ikinci motor aynı JAR'ı arka planda bir kez
  çevirir (büyük JAR'larda birkaç dakika sürebilir).
- **Sınıf arama:** Arama kutusuna sınıf adı yazılır; liste paket adı olmadan yalnızca sınıf
  adını gösterir (örneğin `ArabaliVapurGecisApplication`). İncelenmesi gereken sınıflar (bir
  motorun çeviremediği, dosya üretmediği veya derleme hatası olan sınıflar) listenin başında
  **⚠** ile, seçilince nedenleriyle gösterilir.
- **Yan yana karşılaştırma:** Solda işin motoru, sağda diğer motor. Satırlar
  eşleştirilir: kırmızı yalnız solda, yeşil yalnız sağda, sarı iki tarafta farklı olan
  satırdır. İki taraf birlikte kayar.
- **Bu Sınıfı ... Çıktısıyla Değiştir & Yeniden Derle:** Seçili sınıfın kodu diğer
  motorun çıktısıyla değiştirilir ve proje Maven ile yeniden derlenir. Karnedeki halka,
  ağaçtaki hata sayıları, `summary-report.md` ve ZIP yeni sonuca göre güncellenir.
  Değiştirilen dosyanın ilk hali saklanır; aynı düğme "Geri Al" olarak ilk motora döner.

### Sekme 3: Bağımlılıklar

JAR'ın bütün kütüphaneleri tek tabloda listelenir. Her kütüphane yalnızca bir gruba düşer;
üstteki **durum hapları** tabloyu bu gruplara göre süzer:

| Hap | Anlamı |
|---|---|
| Artifactory FOUND | Sürüm kütüphanenin kendi JAR'ından geldi (pom.properties, manifest) ve depoda bulundu. |
| BOM / POM ile Tamamlanan | Sürüm uygulamanın pom'undan, `Class-Path`'ten veya bir BOM'dan tamamlandı ve depoda bulundu. |
| lib/ Klasörüne Alınan | Depoda doğrulanamadı; JAR'ı projenin `lib/` klasörüne kopyalandı. |
| Çözülemeyen | Doğrulanamadı ve kopyalanacak bir JAR da yok (örneğin yalnızca import'lardan tanındı). |

Karnedeki "Artifactory'de bulundu" sayısı ilk iki grubun toplamıdır. Tabloda **sürüm
kaynağı**, Artifactory doğrulamasının sonucu ve sorulan adres görünür. **Kopyala** düğmesi
kütüphanenin hazır Maven `<dependency>` bloğunu panoya koyar (`lib/` satırlarında üretilen
`pom.xml`'deki `system` bloğunun aynısı). Arama kutusu ve süzülen satırların hepsini
kopyalayan **Görünenleri kopyala** düğmesi de vardır.

### Sekme 4: Bytecode

- **Bozuk sınıf bandı:** ASM'in okuyamadığı `.class` dosyaları üstte nedenleriyle
  listelenir; hepsi okunduysa yeşil bir satır görünür.
- **Sınıf tablosu:** Her sınıfın bytecode sürümü, annotation'ları ve kullandığı dış paket
  sayısı. Arama kutusu ve "İç sınıfları göster" anahtarı vardır.
- **Detay çekmecesi:** Tablodan bir sınıfa tıklanınca sağdan açılır: bytecode sürümü,
  arşiv içindeki yol, bütün annotation'lar, dış paketler ve her paketin ait olduğu
  kütüphane. "Kod Stüdyosu'nda aç" düğmesi sınıfın `.java` dosyasını açar.
- **Paket haritası:** Solda uygulamanın paketleri, sağda kullandıkları kütüphaneler.
  Çizgi kalınlığı o kütüphaneyi kullanan sınıf sayısını gösterir. Bir kutunun üstüne
  gelince ya da tıklayınca bağlantıları öne çıkar; bir pakete çift tıklayınca tablo o
  pakete süzülür. Katalogda karşılığı olmayan paket aileleri kesik turuncu kutuyla
  ("com.google.* (bilinmeyen)") gösterilir. Harita uygulamanın kendi çizdiği SVG'dir.

### Sekme 5: Çözüm Merkezi

- **İşaretlenebilir liste:** `summary-report.md`'deki "Elle incelenmesi gerekenler"
  maddeleri kategori etiketleriyle (Derleme, Decompile, Bozuk sınıf, Bağımlılık, Proje)
  listelenir. İncelenen maddeye tik atılır; tikler tarayıcıda (localStorage) saklanır,
  sunucuya gitmez. "İncelenenleri gizle" anahtarı vardır.
- **Stüdyoda Satıra Git →** dosyayı Kod Stüdyosu'nda hatalı satırda açar.
  **Vineflower Diff ile Karşılaştır →** sınıfı Sekme 2'de açar.
- **Maven terminali:** Son derlemenin çıktısı. **Sadece [ERROR] satırlarını filtrele**
  anahtarı, terminal içi arama (eşleşmeler sarı), **Logu kopyala** ve **⛶** (terminali tam
  ekran yapar; tekrar basınca veya Esc ile çıkılır) düğmeleri vardır. Çok uzun çıktılarda
  son 2 MB gösterilir.

### Java Yükseltme stüdyosu (modül 2)

`/upgrade` sayfası son 1 saatte kurtarılan projeleri listeler; stüdyodaki
"Java 21'e Yükselt →" düğmesi doğrudan `/upgrade/{id}` sayfasını açar. Sayfada hedef LTS
sürümü (Java 11, 17, 21; projenin şu anki sürümünden eski olanlar seçilemez) ve göç
kuralları seçilir: pom.xml güncellemesi, JDK'dan çıkarılan modüllerin (JAXB, JAX-WS,
javax.annotation, activation) eklenmesi ve isteğe bağlı `javax.*` → `jakarta.*`
dönüşümü. Sonuçta değişen dosyalar öncesi/sonrası farkıyla, Maven derleme sonucu ve
yükseltilmiş projenin ZIP'i gösterilir.

> **Durum:** Arayüz hazırdır; dönüşüm motoru (backend) adım adım yazılıyor
> ("Java yükseltme backend planı", 16 adım).
> Hedefler iki yönlü olacak: 8, 11, 17, 21, 25 arasında yukarı ve aşağı. Bitenler: 1. iş ve
> depolama, 2. proje yükleme, 3. kaynak sürüm tespiti, 4. kural motoru iskeleti (kural seti
> henüz boş). Dönüşümü yapan kurallar ve başlat ucu henüz yok; sayfa hâlâ "motor henüz hazır değil" uyarısını gösterir ve yeni uçlara
> bağlı değildir (ön yüz bağlantısı 13. adımda). Kalan uç noktalar aşağıdaki tabloda
> "planlanan" olarak işaretlidir.

**Dönüşüm işi.** Her dönüşüm kendi işidir (`UpgradeJob`, durum `NONE` → `RUNNING` →
`READY`/`FAILED`) ve kendi klasöründe çalışır: geçici klasör altında
`ibb-phoenix-upgrade/upgrade-<id>/`. Proje iki kez kopyalanır: `before/` hiç değişmez,
`after/` kuralların çalışacağı kopyadır. Kopyalara `target/`, `.git/`, `.idea/`, `.vscode/`,
`.settings/` klasörleri (her modülde) ve sembolik bağlar alınmaz. İş, bittikten 1 saat sonra
(başlatılmamışsa oluşturulduktan 1 saat sonra) klasörüyle silinir (`phoenix.web.job-retention`);
çalışan iş silinmez. Uygulama yeniden başlarken eski `upgrade-*` klasörleri temizlenir. Bir iş
bir kez dönüştürülür; yeni dönüşüm yeni iş ister.

**Proje nereden gelir?** İki yol vardır:

- **Maven projesi (.zip) yükleme:** Yalnızca `.zip` kabul edilir. `pom.xml` zip'in kökünde ya da
  her şeyi içeren tek bir üst klasörde olmalıdır (GitHub'ın "Download ZIP"i gibi:
  `demo-main/pom.xml`); ikisinde de varsa kök seçilir, daha derindeki pom'lar modül sayılır.
  macOS'un eklediği `__MACOSX/` ve `.DS_Store` hiç dikkate alınmaz ve kopyalanmaz. Zip doğrudan
  `before/` içine açılır (üst klasör atılarak), sonra `after/`'a kopyalanır; yüklenen zip
  saklanmaz. Dosya adları UTF-8 okunur, okunamazsa Windows'un Türkçe kod sayfası CP857 ile
  tekrar denenir. `build.gradle` varsa "Gradle projeleri desteklenmiyor", pom yoksa
  "Zip'te pom.xml bulunamadı" hatası döner.
- **Kurtarılmış proje:** Son 1 saatte tam kurtarması başarıyla biten ve proje klasörü duran
  bir iş (hızlı röntgen olmaz). Proje adı JAR'ın adıdır.

> **Uyarı:** Zip güvenliği (zip-slip yani `../` ile klasör dışına yazma, dosya sayısı ve boyut
> sınırı) planın 14. adımındadır ve henüz yoktur. O adıma kadar yalnızca güvendiğiniz kendi
> zip'lerinizi yükleyin.

**Kaynak sürüm tespiti.** İş oluşturulurken kök `pom.xml`'den Java sürümü bir kez okunur
(`SourceReleaseDetector`). Kurtarma akışının orijinal pom için kullandığı kurallar aynen
kullanılır (`MavenPomGenerator.declaredJavaLevel`): sırasıyla `maven.compiler.release`,
`java.version`, `maven.compiler.target`, `maven.compiler.source`, sonra
`maven-compiler-plugin`'in `release`, `target`, `source` ayarı; `1.8` → 8. `${...}`
değişkenleri pom'un (ve varsa parent'ın) özellikleriyle çözülür. Kök pom'da değer yoksa ve
parent pom projenin içindeyse (`<relativePath>`), oradan okunur. Modüllere bakılmaz. Hiçbir şey
tahmin edilmez: bulunamazsa `sourceRelease` boş döner, `sourceMessage` nedenini söyler (ör.
"pom.xml'deki maven.compiler.release değeri çözülemedi", "parent pom projenin içinde olmadığı
için okunamadı") ve sayfa sürümü kullanıcıya sordurur. Listede olmayan sürümler (ör. 1.6, 15)
olduğu gibi döner, `supported: false` ile işaretlenir.

**Kural motoru.** `JavaUpgradeService` dönüşümü `after/` kopyası üzerinde çalıştırır.
`UpgradePlanner` dönüşümü yan yana sürümler arasındaki adımlara böler: 8→21 = 8→11, 11→17,
17→21; 21→8 = 21→17, 17→11, 11→8. İki tür kural vardır ve türünü kuralın `RuleRegistry`
içinde eklendiği liste belirler:

- **Adım kuralı** tek bir sürüm sınırına aittir ve yalnızca o adımda çalışır (ör. 8→11'de
  JAXB ekleme, 17→11'de record geri yazma). Her özellik kendi adımında bir kez değişir; aynı
  kod iki kez dönüştürülmez.
- **Dönüşüm kuralı** sürüm zincirinden bağımsızdır ve bütün dönüşümde bir kez çalışır (ör.
  pom.xml'e doğrudan hedef sürümü yazmak; ara sürümler yazılmaz).

Sıra: önce adım kuralları adım sırasıyla, sonra dönüşüm kuralları; pom hedef sürümünü yazan
kural en sondadır. Her kural kaynak, hedef ve o anki adımı görür (`UpgradeContext`).
Ara sürümlerde derleme yapılmaz; proje en sonda bir kez, hedef JDK ile derlenecektir
(planın 11. adımı). `javax.*` → `jakarta.*` standart dönüşümde yapılmaz; bu geçiş Java
sürümüne değil Spring Boot 3 / Jakarta geçişine bağlıdır (plan, 8. adım).

Java dosyaları JavaParser ile okunur ve yazılır (`JavaSources`): bütün modüllerdeki
`src/main/java` ve `src/test/java` (`target/` hariç), Java 25 sözdizimiyle (aşağı yönlü
dönüşümde record gibi yeni yapılar da okunabilsin diye). Bir kural yalnızca değiştirdiği
kısmı yeniden yazdırır, dosyanın geri kalanı olduğu gibi kalır; böylece önce/sonra farkında
yalnızca gerçek değişiklikler görünür. UTF-8 okunamayan veya ayrıştırılamayan dosya
değiştirilmez, elle incelenecekler listesine bir kez yazılır ve dönüşüm sürer.

İş iki liste tutar. **Yapılanlar** (`appliedNotes`): bir satırın neden ve hangi kural
tarafından değiştiğini söyler (ör. "8→11 adımında pom.xml'e jaxb-api eklendi"); önce/sonra
farkı bunu gösteremez. **Elle incelenecekler** (`manualReviewNotes`): farkta hiç görünmeyen
ama kullanıcının bakması gereken uyarılar ve okunamayan dosyalar. Her not adımı, kuralı,
dosyayı ve satırı taşır. Hangi dosyaların değiştiği `before/` ile `after/` karşılaştırmasından,
hangi adımların çalıştığı kaynak ve hedef sürümden (`UpgradePlanner`) çıktığı için ayrıca
tutulmaz. İş üç sürüm bilgisi taşır: `detectedJavaVersion` (pom.xml'den tespit edilen),
`sourceJavaVersion` (dönüşümün başladığı, kullanıcının seçtiği) ve `targetJavaVersion` (hedef). Bir kural hata verirse sonraki kurallar çalışmaz, iş `FAILED` olur ve
hata mesajı yeri söyler (ör. "8→11 adımında 'JAXB bağımlılıkları' kuralı hata verdi: …");
o ana kadar toplananlar saklanır. Geçersiz kaynak/hedef (aynı sürüm, listede olmayan sürüm)
işi başlatmaz, iş `NONE` kalır. Listeler sayfada 13. adımda, indirilebilir raporda 16. adımda
gösterilecek.

### Web uç noktaları

Arayüzün kullandığı uç noktalar `/web/jobs` altındadır. Komut satırı ve `POST /analyze`,
`POST /convert` uçları değişmedi.

| Uç nokta | Ne yapar |
|---|---|
| `POST /web/jobs` | JAR'ı yükler ve işi başlatır (`file`, `profile=FULL\|QUICK`, `decompiler`). |
| `GET /web/jobs/{id}` | İşin durumu ve günlüğü (JSON). |
| `GET /web/jobs/{id}/events` | Canlı ilerleme (Server-Sent Events). |
| `GET /web/jobs/{id}/report.md`, `/project.zip` | Rapor ve proje indirme. |
| `GET /web/jobs/{id}/tree`, `/file?path=` | Proje ağacı ve tek dosyanın metni. |
| `GET /web/jobs/{id}/errors?path=`, `/usages?path=` | Dosyanın derleme hataları ve sınıfın kullanımları. |
| `GET /web/jobs/{id}/compare`, `/compare/class?path=` | İki motorun sınıf listesi ve tek sınıfın iki çıktısı. |
| `POST /web/jobs/{id}/compare/swap?path=&engine=` | Sınıfı seçilen motorun koduyla değiştirir ve yeniden derler. |
| `GET /web/jobs/{id}/dependencies` | Sekme 3: kütüphaneler, grupları ve `<dependency>` blokları. |
| `GET /web/jobs/{id}/bytecode` | Sekme 4: sınıflar, okunamayan sınıflar ve paket haritası. |
| `GET /web/jobs/{id}/resolution`, `/maven-log` | Sekme 5: inceleme listesi ve son Maven çıktısı (metin). |
| `POST /web/upgrade` | Maven projesi zip'ini yükler (`file`) ve dönüşüm işi açar. `201` ve iş bilgisi döner. |
| `POST /web/upgrade/from-recovery/{recoveryId}` | Kurtarılmış bir işin projesinden dönüşüm işi açar. `201`; iş yoksa `404`, uygun değilse `409`. |
| `GET /web/upgrade/{id}` | İş bilgisi: `id`, `projectName`, `recoveryJobId`, `state`, `sourceRelease`, `sourceOrigin` (ör. `pom.xml, maven.compiler.release`), `sourceMessage`, `supported`. *Planlanan ek:* değişen dosyalar, notlar, derleme sonucu, son log satırları. |
| `POST /web/upgrade/{id}?target=&modules=&jakarta=` | *Planlanan:* dönüşümü başlatır. |
| `GET /web/upgrade/{id}/diff?path=`, `/project.zip` | *Planlanan:* bir dosyanın öncesi/sonrası ve yükseltilmiş projenin ZIP'i. |

`/web/upgrade` uçlarının hataları `{"error": "..."}` biçimindedir: `400` (boş dosya, `.zip`
değil, bozuk zip, pom.xml yok, Gradle projesi), `404` (iş yok), `409` (kurtarma işi uygun değil).

Dosya okuyan bütün uçlar istenen yolu `normalize()` edip proje klasörünün içinde kalıp
kalmadığını (`startsWith`) kontrol eder; `../` ile proje dışına çıkılamaz. Bu kurallar
ve "CDN yok" kuralı `WebSecurityTest` ile otomatik olarak sınanır.

## Üretilen proje ve raporlar

`--output` klasörüne (veya `/convert` zip'ine) şu yapı yazılır:

```text
proje/
├── pom.xml                  Maven tanımı: Java sürümü ve bağımlılıklar
├── settings.xml             Maven'ı kurum Artifactory'sine yönlendiren ayar
├── .mvn/maven.config        Maven'ın settings.xml'i otomatik kullanmasını sağlar
├── src/main/java/           Decompile edilmiş Java kaynakları
├── src/main/resources/      JAR'daki yml, properties, xml vb. dosyalar
├── lib/                     Artifactory'de doğrulanamayan gömülü kütüphanelerin JAR'ları
├── analysis-report.json     Ayrıntılı analiz raporu (makine için)
├── summary-report.md        Özet rapor (insan için)
├── summary-report.json      Özet raporun JSON hali
├── README.md
└── .gitignore
```

**İlk bakılacak dosya `summary-report.md`'dir.** En üstte kalın yazılmış tek
cümlelik bir sonuç vardır. Bu cümle derlemenin nasıl bittiğine göre değişir:

| Derleme | Özet cümlesi (örnek) |
|---|---|
| Başarılı | **6 sınıf bulundu; 6 tanesi derlendi.** |
| Hatayla bitti | **6 sınıf bulundu: 5 sınıfta derleme hatası yok, 1 sınıf elle düzeltilmeli.** |
| Hiç tamamlanmadı (zaman aşımı, Maven bulunamadı, bağımlılık indirilemedi) | **6 sınıf bulundu; derleme tamamlanamadığı için (TIMED_OUT) hiçbir sınıf doğrulanamadı.** |

Derleme hatayla bittiğinde javac genellikle hiçbir `.class` dosyası yazmaz. Bu yüzden
araç o durumda `.class` dosyalarına değil derleme hatalarına bakar: kaynak dosyası
üretilmiş ve hakkında hata bildirilmemiş sınıflar "derleme hatası yok" sayılır.
Sayımda yalnızca üst düzey sınıflar sayılır: iç sınıflar (`Dis$Ic`) kendi dış
sınıflarının dosyasının parçasıdır, `package-info` ve `module-info` da sayılmaz. Bir derleme hatası
projedeki bir dosyaya bağlanamazsa araç tahmin yapmaz ve "hiçbir sınıf
doğrulanamadı" der; o hata yine de "Elle incelenmesi gerekenler" altında listelenir.

Artifactory'de bulunamayan ya da durumu doğrulanamayan kütüphane varsa cümlenin
sonuna "Ayrıca 5 kütüphane elle incelenmeli." gibi bir ek gelir.

Cümlenin altında şunlar listelenir:

- Derleme hatası olmayan sınıflar ve olanlar.
- Artifactory'de bulunamayan ve durumu doğrulanamayan kütüphaneler.
- Sürümü kütüphanenin kendi JAR'ı dışından tamamlanan kütüphaneler ve sürümün
  nereden geldiği (uygulamanın `pom.xml`'i, `Class-Path` ya da bir BOM). Ayrıntısı
  [Sürümü bilinmeyen kütüphaneler](#sürümü-bilinmeyen-kütüphaneler) bölümünde.
- Elle incelenmesi gerekenler: okunamayan (bozuk) sınıf dosyaları, decompile
  hataları, derleme hataları (dosya, satır ve neden), kaynak dosyası hiç
  üretilemeyen sınıflar, Java sürümü yükseltilen eski JAR'lar ve kütüphane sorunları.

Bozuk bir sınıf dosyası analizi durdurmaz: o sınıf atlanır, "Elle incelenmesi
gerekenler" altında nedeniyle listelenir ve sınıf sayısından düşülmez.

`analysis-report.json` ise JAR'ın tüm analizini içerir: sınıf listesi, her sınıfın
Java sürümü, kullandığı dış paketler, tespit edilen framework'ler, Maven bilgileri,
kütüphane kataloğu ve decompile hataları.

## Artifactory ve settings.xml

Araç kurumun JFrog Artifactory deposunu iki yerde kullanır. **Maven Central'a
dışarıdan bakılmaz.**

### 1. Kütüphaneleri doğrulama (analiz sırasında)

Araç, JAR'ın içindeki her kütüphane için Artifactory'de aynı sürümün olup
olmadığına bakar. Örneğin `spring-core 5.3.31` için şu adrese bir `HEAD` isteği
atılır (dosya indirilmez):

```text
http://sdlc2:8282/artifactory/repo/org/springframework/spring-core/5.3.31/spring-core-5.3.31.jar
```

Sonuç üç durumdan biridir ve projeye etkisi farklıdır:

| Durum | Ne zaman | Üretilen projede |
|---|---|---|
| **bulundu** | Depo `200` döndü | `pom.xml`'e normal bağımlılık olarak eklenir. |
| **bulunamadı** | Depo `404` döndü | JAR'ın kendisi `lib/` klasörüne kopyalanır ve `pom.xml`'e `system` kapsamlı bağımlılık olarak eklenir (Maven bunun için uyarı verebilir, derlemeyi engellemez). |
| **belirsiz** | Bağlantı hatası, zaman aşımı, `401` gibi başka bir cevap, ya da kütüphanenin Maven koordinatı bulunamadı | "Bulunamadı" ile aynı: JAR `lib/`'e kopyalanır ve `system` kapsamıyla eklenir. Ayrıca `summary-report.md`'de "durumu doğrulanamayan kütüphaneler" altında listelenir. |

Kısacası yalnızca **bulundu** olan kütüphaneler depodan gelir; JAR'ın içinde gömülü
olan diğer bütün kütüphaneler `lib/`'e kopyalanır. Böylece proje, depo durumu
belirsiz kalan kütüphaneler yüzünden derlenemez hale gelmez. Yalnızca paket adından
tanınan bir kütüphanenin JAR dosyası elimizde olmadığı için o kopyalanamaz.

"Belirsiz" ile "bulunamadı" ikisi de `lib/`'e gitse de raporda bilerek ayrı tutulur:
depoya ulaşılamaması, kütüphanenin depoda olmadığı anlamına gelmez.

"Belirsiz" iki farklı nedenden olabilir. `summary-report.md`'nin "Elle incelenmesi
gerekenler" bölümü hangisi olduğunu yazar:

| Mesaj | Anlamı | Ne yapılmalı |
|---|---|---|
| `Maven koordinatı bulunamadı; depoda aranamadı.` | JAR'da `pom.properties` yok ve paket tablosunda karşılığı yok; depoya **hiç istek atılmadı**. Örnek: `tomcat-embed-core`, `spring-jcl`. | `groupId` ve `artifactId`'yi elle belirle. |
| `Sürümü bilinmediği için depoda aranamadı` | Kütüphane yalnızca paket adından tanındı ve [sürümü hiçbir kaynaktan](#sürümü-bilinmeyen-kütüphaneler) bulunamadı. | Sürümü elle belirle. |
| `Depodan net cevap alınamadı (neden)` | Depoya istek atıldı ama `200` veya `404` dönmedi (bağlantı hatası, zaman aşımı, `401` vb.). | Ağ, VPN ve depo yetkisini kontrol et. |

Gömülü bir JAR'ın mesajının sonunda "JAR lib/ klasörüne kopyalandı ve pom.xml'e system
kapsamıyla eklendi." yazar.

### pom.xml nasıl oluşur

Maven ile paketlenen JAR'ların çoğunda uygulamanın orijinal `pom.xml`'i
`META-INF/maven/<groupId>/<artifactId>/pom.xml` altında durur. Araç bunu en güvenilir
bilgi olarak kabul eder:

1. **Orijinal pom varsa esas odur.** Dosya olduğu gibi projeye yazılır: `<parent>`,
   starter'lar, `test` kapsamlı bağımlılıklar, eklentiler (`spring-boot-maven-plugin`
   dahil) ve Java sürümü korunur.
2. **Maven pom'u çözer.** Projedeki `settings.xml` ile (yani yalnızca Artifactory'den)
   `mvn dependency:list` çalışır. Çıkan liste pom'un doğrudan ve geçişli olarak getirdiği
   bütün kütüphanelerdir. `BOOT-INF/lib` içindeki bir JAR bu listedeyse (dosya adı
   `artifactId-sürüm.jar` ile birebir) Maven onu zaten getirecektir; pom'a ayrıca
   eklenmez ve `lib/`'e kopyalanmaz. `pom.properties`'i olmayan JAR'lar da
   (örneğin `tomcat-embed-core`, `spring-jcl`) böylece doğru `groupId` ile bulunur.
3. **Yalnızca eksikler eklenir.** Listede olmayan JAR'lar için bilinen kural geçerlidir:
   Artifactory'de **bulundu** ise pom'a normal bağımlılık, değilse `lib/` üzerinden
   `system` bağımlılık olarak eklenir. Eklenenler pom'da
   `<!-- İBB-Phoenix: ... -->` yorumundan sonra durur; orijinal satırlara dokunulmaz.
4. **Java sürümü.** Orijinal pom'daki değer (`maven.compiler.release`, `java.version`,
   `maven.compiler.source/target` ya da `maven-compiler-plugin` ayarı) korunur.
   Sınıfların bytecode sürümünden farklıysa `summary-report.md` bunu yazar. Pom hiç
   Java sürümü belirtmiyor ve `<parent>`'ı da yoksa bytecode sürümü eklenir.
5. **Maven pom'u çözemezse orijinal pom yine korunur.** Örneğin depo bir kütüphaneyi
   vermiyorsa (`401 Unauthorized`, bulunamayan parent) `dependency:list` başarısız olur.
   Bu durumda orijinal pom olduğu gibi bırakılır, yalnızca 2. ve 3. adımlar (karşılaştırma
   ve eksiklerin eklenmesi) atlanır; `lib/`'e de bir şey kopyalanmaz. `summary-report.md`
   "Orijinal pom.xml korundu ancak dependency:list çözülemediği için eksik bağımlılık
   kontrolü yapılamadı" der ve Maven'ın asıl nedenini ("Nedeni: ...") yazar. Depodaki sorun
   giderilince proje başka bir şey yapmadan derlenir.
6. **Geri dönüş.** Yalnızca orijinal pom dosyası okunamıyorsa (bozuk XML) `pom.xml`
   aşağıdaki gibi analizden üretilir. JAR'da orijinal pom yoksa da (`fixture-simple`,
   karıştırılmış JAR'lar) akış öncekiyle aynıdır.

`spring-boot-jarmode-*` JAR'ları kütüphane değil, Spring Boot'un paketleme aracıdır;
orijinal pom kullanıldığında projeye alınmaz (`spring-boot-maven-plugin` paketlerken
kendisi ekler). `summary-report.md`'nin başındaki "pom.xml kaynağı" satırı hangi yolun
kullanıldığını söyler.

### Sürümü bilinmeyen kütüphaneler

İçinde `lib/` olmayan düz JAR'larda kütüphaneler yalnızca paket adından tanınır
(örneğin `org.slf4j` → `slf4j-api`) ve sürümleri bilinmez. Sürümsüz bir kütüphane
`pom.xml`'e yazılamaz. Araç sürümü şu sırayla arar ve **hiçbir aşamada tahmin yapmaz**:

1. **Kesin kaynaklar (JAR'ın kendisi):**
   - Uygulama JAR'ındaki orijinal `META-INF/maven/.../pom.xml`. Sürüm aynı pom'daki bir
     özellikten geliyorsa (`${jackson.version}`) çözülür; parent pom'daki bir özelliğe
     bağlıysa bu adımda kullanılmaz.
   - Manifest'teki `Class-Path` girdisi (örneğin `lib/slf4j-api-1.7.36.jar`). Bilinen
     classifier'lar sürümden ayrılır (`...-4.1.100.Final-linux-x86_64.jar` → `4.1.100.Final`;
     `guava-32.1.3-jre.jar`'daki `-jre` ise sürümün parçası olarak kalır). Tarih damgalı
     snapshot adları (`foo-1.0.0-20231201.123456-3.jar`) şimdilik kullanılmaz, çünkü Maven
     bunları `1.0.0-SNAPSHOT` klasöründe tutar ve kendi adlarıyla doğrulanamazlar.
2. **BOM:** BOM (Bill of Materials), bir kütüphane ailesinin birlikte test ettiği
   sürümlerin listesidir; örneğin `spring-boot-dependencies-2.7.18.pom`. Okunan BOM'lar
   kesin bir sürümden seçilir:
   - Uygulamanın `pom.xml`'indeki `<parent>` (örneğin `spring-boot-starter-parent 2.7.18`),
     Maven'daki gibi kendi parent'larıyla birlikte.
   - Uygulamanın `pom.xml`'inin `import` ettiği BOM'lar.
   - Sürümü kesin bilinen bazı kütüphanelerin BOM'u: `spring-boot` → `spring-boot-dependencies`,
     `spring-core` → `spring-framework-bom`, `jackson-databind` → `jackson-bom`,
     `log4j-api` → `log4j-bom`. Böyle seçilen bir BOM, ancak o kütüphaneyi tam aynı
     sürümle listeliyorsa kullanılır.

   BOM'lar kurum Artifactory'sinden (`phoenix.artifactory.base-url`) indirilir.
   İki BOM aynı kütüphane için farklı sürüm veriyorsa sürüm boş bırakılır.
3. **Hiçbiri:** Kütüphane raporda "sürüm bilinmiyor" olarak kalır ve nedeni yazılır.

Bulunan sürüm de Artifactory'de `HEAD` isteğiyle doğrulanır; yalnızca **bulundu**
olanlar `pom.xml`'e girer. `summary-report.md`'de "Sürümü pom.xml, Class-Path veya
BOM'dan tamamlanan kütüphaneler" bölümü her birinin sürümünü ve kaynağını gösterir.
JSON raporunda her kütüphanenin `versionSource` alanı vardır.

Sürümü eksik bir kütüphane yoksa bu adım hiç çalışmaz ve depoya istek atılmaz.

### 2. Üretilen projenin derlenmesi (`settings.xml`)

Üretilen her projenin kökünde şu `settings.xml` bulunur:

```xml
<settings>
    <mirrors>
        <mirror>
            <id>ibb-phoenix-artifactory</id>
            <url>http://sdlc2:8282/artifactory/repo</url>
            <mirrorOf>*</mirrorOf>
        </mirror>
    </mirrors>
</settings>
```

`<mirrorOf>*</mirrorOf>`, Maven'ın **bütün** indirmelerini (kütüphaneler ve Maven
eklentileri) bu adrese yönlendirir. Böylece proje hangi bilgisayarda açılırsa açılsın
her şey kurum deposundan gelir.

Maven normalde proje içindeki `settings.xml`'i kendiliğinden okumaz. Bu yüzden
araç `.mvn/maven.config` dosyasına şunu yazar:

```text
-s
settings.xml
```

Bu sayede proje klasöründe `mvn compile` yazmak yeterlidir; `-s settings.xml`
parametresini her seferinde eklemek gerekmez. Proje klasörünün dışından çalıştırıyorsan
ayarı elle ver: `mvn -s yol/settings.xml -f yol/pom.xml compile`.

**IntelliJ IDEA:** IntelliJ `.mvn/maven.config` dosyasını her zaman okumayabilir. Bağımlılıklar
inmiyorsa **Settings → Build, Execution, Deployment → Build Tools → Maven** altında
**User settings file** olarak projedeki `settings.xml`'i seç.

### Kurum ağı dışında denemek

`sdlc2` adresine kurum ağı veya VPN dışından ulaşılamaz. Geliştirme sırasında aracı
denemek için depo adresini Maven Central olarak verebilirsin:

```bash
ibb-phoenix app.jar --output ./app-proje \
  --phoenix.artifactory.base-url=https://repo.maven.apache.org/maven2
```

Bu ayar hem doğrulamada hem üretilen `settings.xml`'de kullanılır. **Yalnızca
geliştirme ve deneme içindir**: bu modda "bulundu", kütüphanenin kurum deposunda
değil Maven Central'da olduğu anlamına gelir. Varsayılan adres değişmez ve kurum
içi adres olarak kalır.

## Derleme JDK'sı nasıl seçilir

Maven pom'daki Java sürümünü okur (`maven.compiler.release`, `java.version` …) ama derlemeyi her zaman
`JAVA_HOME`'daki JDK ile yapar; doğru JDK'yı kendisi seçmez. Bu yüzden araç Maven'ı başlatmadan önce
`JAVA_HOME`'u projenin sürümüne uyan JDK'ya ayarlar (hem `dependency:list` hem `mvn compile` için).

1. **Projenin sürümü:** JAR'da orijinal pom varsa onun Java sürümü, yoksa sınıfların bytecode sürümü.
2. **JDK'lar:** `phoenix.jdks.dir` klasörlerindeki (virgülle birden fazla verilebilir) her alt klasör
   bir JDK sayılır. Sürüm, JDK'nın `release` dosyasından (`JAVA_VERSION="17.0.12"`) okunur; dosya yoksa
   `bin/java -version` sorulur. Klasör adlarının önemi yoktur, macOS'taki `Contents/Home` yapısı tanınır.
   İçinde `bin/javac` olmayan klasörler (JRE) atlanır. Klasör her derlemede yeniden okunur; yeni bir JDK
   eklemek için aracı yeniden başlatmak gerekmez.
3. **Seçim:**
   - Aynı sürümde JDK varsa o kullanılır.
   - Yoksa bir üst sürüm kullanılır (örneğin Java 11 projesi için JDK 17) ve raporda yazar.
   - **Java 8 istisnası:** pom `--release` kullanıyorsa (`maven.compiler.release` veya `<release>`),
     JDK 8'in javac'ı bu seçeneği tanımadığı için JDK 8 yerine bir üst JDK seçilir. Projeyi yazan da
     böyle derlemiştir. Orijinal pom'u olmayan JAR'lar için araç Java 8 projelerinde `release` yerine
     `maven.compiler.source/target 1.8` yazar; bu projeler JDK 8 ile derlenir (Java 9 ve üstü için
     `maven.compiler.release` yazılmaya devam eder).
   - Uygun JDK hiç yoksa (veya ayar boşsa) aracın kendi JDK'sı kullanılır; araç javac içermeyen bir
     Java ile açıldıysa kullanıcının `JAVA_HOME`'u olduğu gibi kalır.
4. **Raporda:** `summary-report.md`'de `Derleme JDK'sı` satırı ve Maven konsolunun ilk satırı hangi JDK'nın
   neden seçildiğini yazar, örneğin `Java 17 (pom: Java 17, /…/corretto-17.0.12/Contents/Home)`.

Varsayılan olarak `src/main/resources/application.properties` içinde
`phoenix.jdks.dir=~/Library/Java/JavaVirtualMachines` yazılıdır; bu yüzden Run tuşu ve `java -jar` ek ayar
istemez. Bu yol **sunucu makinesine** aittir (derleme sunucuda yapılır, kullanıcılar tarayıcıdan bağlanır).
Sunucu başka bir makineye taşınırsa bu satırı o makinedeki JDK klasörüne göre değiştir
(örneğin Linux'ta `/usr/lib/jvm`, Windows'ta `C:/Program Files/Java`). Komut satırında verilen
`--phoenix.jdks.dir` bu değeri ezer.

macOS örneği (IntelliJ'nin indirdiği JDK'lar ve sistem klasörü birlikte):

```bash
java -jar target/ibb-phoenix.jar --phoenix.mode=server \
  --phoenix.jdks.dir=~/Library/Java/JavaVirtualMachines,/Library/Java/JavaVirtualMachines
```

## Ayarlar

Ayarlar komut satırında `--ad=değer` biçiminde verilir. Sunucu modunda da aynı
şekilde, sunucuyu başlatırken eklenir.

| Ayar | Varsayılan | Açıklama |
|---|---|---|
| `phoenix.decompiler` | `cfr` | Decompiler: `cfr` veya `vineflower`. |
| `phoenix.artifactory.base-url` | `http://sdlc2:8282/artifactory/repo` | Kütüphane doğrulaması ve üretilen `settings.xml` için depo adresi. |
| `phoenix.project-build.timeout-seconds` | `180` | Üretilen projenin derlenmesi için süre sınırı (saniye). |
| `phoenix.jdks.dir` | `~/Library/Java/JavaVirtualMachines` (`application.properties`) | Derleme JDK'larının bulunduğu klasör(ler), virgülle ayrılır. Sunucu makinesine aittir; sunucu değişirse güncellenmelidir. Boşsa aracın kendi JDK'sı kullanılır. Bkz. [Derleme JDK'sı nasıl seçilir](#derleme-jdksı-nasıl-seçilir). |
| `phoenix.maven.executable` | Windows'ta `mvn.cmd`, diğerlerinde `mvn` | Maven `PATH`'te değilse tam yolu verilir. |
| `phoenix.maven.local-repository` | (boş) | Verilirse üretilen proje bu yerel Maven deposunu kullanır (testler için). |
| `phoenix.mode` | (boş) | `server` verilirse REST sunucusu ve web stüdyosu başlar. |
| `phoenix.web.max-parallel-jobs` | `2` | Web stüdyosunda aynı anda çalışabilecek iş sayısı. |
| `phoenix.web.job-retention` | `PT1H` | Web işlerinin ve Java dönüşüm işlerinin, klasörleriyle birlikte saklanma süresi (ISO-8601 süre). Dönüşüm işleri geçici klasör altında `ibb-phoenix-upgrade` içinde tutulur. |
| `phoenix.web.work-directory` | geçici klasör altında `ibb-phoenix-web` | Web işlerinin yüklenen JAR'ı ve üretilen projesi için çalışma klasörü. |
| `server.port` | `8080` | Sunucu portu. |
| `spring.servlet.multipart.max-file-size` | `200MB` | REST ile yüklenebilecek en büyük dosya. `max-request-size` ile birlikte değiştirilmelidir. |

## Neler yapabilir

- **JAR içeriğini listeler:** sınıflar, kaynak dosyalar ve `META-INF` girdileri.
- **Bytecode analizi yapar:** Her sınıfın Java sürümünü (örneğin major 52 → Java 8),
  annotation'larını ve kullandığı dış paketleri çıkarır. JDK paketleri (`java.*`,
  `javax.swing` vb.) dış paket sayılmaz. Uygulamanın kendi sınıfları da sayılmaz:
  `controller` paketindeki bir sınıfın kullandığı `service` paketi, oradaki sınıflar
  JAR'da olduğu için dış paket değildir. Kontrol paket değil sınıf düzeyinde yapılır;
  uygulamayla aynı paketteki ama JAR'da olmayan bir sınıf bir kütüphaneden geldiği
  için onun paketi dış paket olarak kalır. Sınıflar JVM'e yüklenmez, yani JAR'daki
  kod hiçbir zaman çalıştırılmaz. Okunamayan (bozuk) bir sınıf dosyası analizi
  durdurmaz; atlanır ve raporlanır.
- **Kullanılan framework'leri tespit eder:** Spring, SLF4J, Jackson, Hibernate gibi
  14 yaygın kütüphane ailesi. `javax` paketlerinden yalnızca Java EE'ye ait olanlar
  (`javax.servlet`, `javax.persistence`, `javax.validation` vb.) "Java EE" sayılır;
  `javax.crypto`, `javax.swing` gibi Java SE paketleri sayılmaz.
- **Maven bilgisini okur:** JAR'daki `pom.properties` ve `MANIFEST.MF` dosyalarından
  `groupId`, `artifactId` ve `version`. İçine başka kütüphaneler gömülmüş JAR'larda
  birden fazla `pom.properties` olabilir; bu durumda yalnızca manifest başlığıyla ya da
  dosya adıyla tek başına eşleşen seçilir. Hiçbiri net değilse tahmin yapılmaz:
  `groupId` boş bırakılır, ad ve sürüm manifest'ten veya dosya adından alınır.
- **Spring Boot fat JAR'larını açar:** `BOOT-INF/lib` ve `WEB-INF/lib` altındaki
  kütüphaneleri bulur ve her birinin Maven bilgisini okur.
- **Uygulama kodunu Spring Boot'un eklediği koddan ayırır:** Fat JAR'larda yalnızca
  geliştiricinin sınıfları (`BOOT-INF/classes/`) analiz edilir, decompile edilir ve
  sayılır; kökteki Spring Boot yükleyici sınıfları (`org/springframework/boot/loader/`)
  dışarıda kalır. Uygulama klasörü manifest'teki `Spring-Boot-Classes` değerinden
  okunur; manifest yoksa ya da okunamıyorsa `BOOT-INF/classes/` klasörünün varlığına
  bakılır. JSON raporunda `jarContents.classFiles` JAR'daki bütün sınıfları,
  `jarContents.applicationClasses` yalnızca uygulama sınıflarını gösterir.
- **Paket adından kütüphane bulur:** 17 yaygın paket için tablo kullanır
  (örneğin `org.springframework.web.servlet` → `spring-webmvc`). Bu kütüphanelerin
  sürümünü uygulamanın `pom.xml`'inden, `Class-Path`'ten ya da bir BOM'dan tamamlar
  ([ayrıntı](#sürümü-bilinmeyen-kütüphaneler)).
- **Decompile eder:** CFR veya Vineflower ile. Decompiler'a yalnızca uygulama
  sınıfları (iç sınıflar dahil) verilir; `BOOT-INF/lib` ve `WEB-INF/lib` altındaki
  kütüphaneler decompile edilmez, yalnızca generic tiplerin ve lambda'ların doğru çözülmesi için
  referans olarak verilir. Çevrilemeyen sınıfları gizlemez, raporlar: CFR'nin
  `failed to decompile` ve Vineflower'ın `$VF: Couldn't be decompiled` notları
  üretilen kaynakta aranır.
- **Kaynak dosyaları korur:** `yml`, `properties`, `xml` dosyalarının yanında
  `META-INF/services`, `spring.factories`, `persistence.xml` gibi çalışma zamanı
  dosyalarını da kopyalar. Build sırasında yeniden üretilen `MANIFEST.MF`,
  `META-INF/maven/**` ve imza dosyaları kopyalanmaz.
- **Derlenebilir bir Maven projesi kurar** ve gerçekten derleyerek sonucu raporlar.
  Derleme hatalarını dosya, satır ve nedeniyle listeler.

## Neler yapamaz

Bu sınırları bilmek, sonucu doğru yorumlamak için önemlidir:

- **Yorumlar geri gelmez.** Derleyici yorumları JAR'a hiç koymaz.
- **Bazı özgün isimler kaybolur.** Yerel değişken ve metot parametresi adları, JAR
  debug bilgisi olmadan derlendiyse `var1`, `var2` gibi adlarla gelir. Kodun
  biçimlendirmesi de özgün haliyle aynı olmaz.
- **Karıştırılmış (obfuscated) JAR'larda sonuç sınırlıdır.** ProGuard gibi araçlarla
  karıştırılmış sınıflar `a`, `b`, `c` gibi anlamsız adlarla çıkar; araç bu adları
  çözemez. Kod okunması zor olur ve bazı sınıflar derlenemeyebilir.
- **Decompile her zaman kusursuz değildir.** Karmaşık generic yapılar, lambda'lar veya
  sıra dışı bytecode bazen hatalı Java kodu üretir. Bu sınıflar
  `summary-report.md`'de elle düzeltilecekler arasında listelenir.
- **Java 7 ve öncesiyle derlenmiş JAR'lar desteklenmez.** Araç Java 8 ve sonrası için
  tasarlandı. `pom.xml`'deki Java sürümü JAR'dan okunur ama en az `8` yazılır, çünkü
  güncel JDK'lar Java 8'den eski hedeflere derleyemez. Böylece eski bir JAR'da derleme
  hemen "release version not supported" hatasıyla durmaz; `summary-report.md` de
  sürümün yükseltildiğini yazar. Eski Java'ya özgü kod yine de elle düzeltme
  gerektirebilir.
- **Birden fazla Java sürümü içeren (multi-release) JAR'larda yalnızca temel sürüm
  kurtarılır.** Bir sınıfın hem kökte hem `META-INF/versions/<sürüm>/` altında kopyası
  varsa kökteki kullanılır; sürüme özel kopyalar projeye alınmaz ve
  `summary-report.md`'de kaç kopyanın alınmadığı yazılır. Yalnızca sürüm klasöründe
  olan bir sınıf en düşük sürümden alınır. `pom.xml`'deki Java sürümü temel sınıflara
  göre belirlenir.
- **WAR dosyaları desteklenmez.** Araç JAR dosyaları için tasarlandı; `WEB-INF/classes`
  altındaki sınıflar doğru eşleştirilmez.
- **Orijinal pom'u olmayan JAR'larda Maven koordinatı bulunamayan gömülü kütüphaneler
  depodan gelmez.** İçinde `pom.properties` olmayan ve paket tablosunda karşılığı
  bulunmayan kütüphaneler (örneğin `tomcat-embed-core`) "belirsiz" kalır ve `lib/`'den
  `system` kapsamıyla kullanılır. Bu kütüphanelerin kendi bağımlılıkları Maven
  tarafından indirilmez. Orijinal pom varsa bu kütüphaneler Maven çözümünden bulunur.
- **Sürümü hiçbir kaynaktan bulunamayan kütüphaneler pom'a girmez.** Yalnızca paket
  adından tanınan bir kütüphanenin sürümü uygulamanın `pom.xml`'inde, `Class-Path`'te
  ve BOM'larda yoksa raporda görünür ama `pom.xml`'e eklenmez.
- **Shaded/uber JAR'lardaki gömülü kütüphaneler ayırt edilmez.** Kütüphane sınıfları
  uygulama sınıflarıyla aynı kökte duruyorsa (örneğin `org/slf4j/...`), araç onları
  uygulama sınıfı sayar ve decompile eder; bağımlılık olarak tanımaz.
- **Artifactory kimlik doğrulaması desteklenmez.** Depo kullanıcı adı/şifre isterse
  doğrulama "belirsiz" sonuç verir ve üretilen `settings.xml`'e `<servers>`
  bölümünün elle eklenmesi gerekir.
- **Orijinal pom'u olmayan JAR'larda proje çalıştırılabilir bir JAR üretmez.** Analizden
  üretilen `pom.xml` derleme içindir; Spring Boot uygulamaları için
  `spring-boot-maven-plugin` elle eklenmelidir. Orijinal pom kullanıldıysa eklenti
  zaten pom'dadır ve `mvn package` çalıştırılabilir JAR üretir.
- **Orijinal pom, depoda olmayan bir kütüphane isterse proje derlenmez.** Pom korunur ama
  Maven o kütüphaneyi indiremez; raporda hangi kütüphane olduğu ve depo cevabı (ör. `401`)
  yazar. Kütüphanenin depoya alınması veya depo yetkisinin verilmesi gerekir.
- **Orijinal pom'u çözmek için Maven bir kez daha çalışır.** `mvn dependency:list`
  derlemeden önce çalışır ve birkaç saniye ekler; zaman aşımı derlemeyle aynıdır.
- **Web stüdyosu WAR dosyası kabul etmez.** Yalnızca `.jar` yüklenebilir.
- **Java Yükseltme stüdyosu henüz yükseltme yapmaz.** Arayüz hazırdır, motoru (backend)
  sonraki geliştirme adımında yazılacaktır.
- **Çözüm Merkezi'ndeki tikler yalnızca o tarayıcıda durur.** Başka bir bilgisayarda
  veya tarayıcıda görünmez.
- **Web stüdyosundaki işler kalıcı değildir.** Sunucu yeniden başlatılınca veya 1 saat
  dolunca iş ve klasörü silinir. Kalıcı sonuç için ZIP'i indir.

## Sorun giderme

| Mesaj veya durum | Nedeni ve çözümü |
|---|---|
| `ibb-phoenix.jar was not found. Run "mvn package" first.` | Araç henüz derlenmemiş. Proje kökünde `mvn package` çalıştır. |
| `Error: Output directory is not empty: ...` | `--output` klasörü dolu. Boş veya hiç olmayan bir klasör adı ver. |
| `Settings must use --name=value form` | Ayar eşittir işaretsiz yazılmış. `--phoenix.decompiler cfr` yerine `--phoenix.decompiler=cfr` yaz. |
| `Build status: START_FAILED` | Maven bulunamadı. `mvn -v` çalışıyor mu kontrol et, ya da `--phoenix.maven.executable=/tam/yol/mvn` ver. |
| Raporda "Orijinal pom.xml korundu ancak dependency:list çözülemediği için eksik bağımlılık kontrolü yapılamadı" | Maven orijinal pom'daki bir kütüphaneyi depodan alamadı. "Nedeni:" kısmına bak: `401 Unauthorized` ise depo bu kütüphaneyi anonim kullanıcıya vermiyor; kütüphaneyi depoya aldır veya yetki iste. Üretilen projede `mvn -B dependency:list` çalıştırınca hangi kütüphane olduğu da görülür. |
| Derleme hatalarında `class, interface, or enum expected` (özellikle `record` satırlarında) | Proje Java 16'dan eski bir javac ile derlenmiş. Raporun `Derleme JDK'sı` satırına bak; `phoenix.jdks.dir`'e projenin sürümündeki JDK'yı ekle. |
| Windows'ta iş `Illegal char <:> at index 2: /C:/...` ile bitiyor | Eski sürümlerdeki bir hata: Maven'ın Windows'taki `/C:/...` yolları okunamıyordu. Güncel sürümde düzeltildi; `mvn package` ile aracı yeniden derle. |
| `Build status: TIMED_OUT` | Derleme 180 saniyeyi aştı (genellikle yavaş ağ). `--phoenix.project-build.timeout-seconds=600` ile süreyi uzat. |
| Analiz çok uzun sürüyor, raporda `Depodan net cevap alınamadı` | Artifactory'ye ulaşılamıyor. Kurum ağına veya VPN'e bağlan, ya da [kurum ağı dışında denemek](#kurum-ağı-dışında-denemek) bölümüne bak. |
| Raporda `Maven koordinatı bulunamadı; depoda aranamadı.` | Ağ sorunu değil. Kütüphanenin `groupId`/`artifactId`'si bulunamadığı için depoya hiç sorulmadı. Ayrıntısı [Artifactory ve settings.xml](#artifactory-ve-settingsxml) bölümünde. |
| IntelliJ bağımlılıkları indiremiyor | [settings.xml](#2-üretilen-projenin-derlenmesi-settingsxml) bölümündeki IntelliJ ayarını yap. |
| `curl: showing headers and --remote-header-name cannot be combined` | `-i` ile `-J` birlikte kullanılamaz. Başlıklar için `-D -` kullan. |
| `localhost:8080` açılmıyor veya eski sayfa geliyor | `target/ibb-phoenix.jar` eski olabilir. `mvn package -DskipTests` ile yeniden derleyip sunucuyu yeniden başlat. |
| Web stüdyosunda F11 çalışmıyor (Mac) | F11 macOS'ta sistem kısayoludur. Editördeki ⛶ düğmesini kullan. |
| Ctrl+K tarayıcının kendi arama kutusunu açıyor | Mac'te ⌘K kullan ya da üst bardaki arama kutusuna tıkla. |
| "Kopyala" çalışmıyor | Pano izni yalnızca `localhost` veya `https` üzerinde tam çalışır; başka bir adresten açıldıysa tarayıcı izin vermeyebilir. |
| Safari tam ekrandayken Esc Safari'yi de küçültüyor | Safari'nin kendi davranışıdır, sayfa engelleyemez. Editördeki "✕ Tam ekrandan çık" düğmesini kullan. |
| Java Yükseltme zip yüklemesinde `Malformed input or input contains unmappable characters` | Sunucunun dil ayarı UTF-8 değil (çoğunlukla Linux'ta `LANG=C`), Türkçe dosya adları diske yazılamıyor. Sunucuyu `LANG=tr_TR.UTF-8` ile başlat. Bkz. [Gereksinimler](#gereksinimler). |
| Java Yükseltme: "Zip'te pom.xml bulunamadı" | `pom.xml` zip'in kökünde veya tek üst klasöründe değil (ör. iki üst klasör var ya da daha derinde). Zip'i proje klasöründen yeniden oluştur. |
| Java Yükseltme: "Gradle projeleri desteklenmiyor" | Yalnızca Maven projeleri dönüştürülür. |
| REST'te `413` | Dosya 200 MB'tan büyük. Sunucuyu `--spring.servlet.multipart.max-file-size=500MB --spring.servlet.multipart.max-request-size=500MB` ile başlat. |

## Geliştiriciler için

### Testler

```bash
mvn verify
```

Bu komut aracı derler, otomatik testleri çalıştırır ve `target/ibb-phoenix.jar`
dosyasını üretir. Testler ağa veya gerçek Maven'a ihtiyaç duymaz.

Gerçek Maven ile uçtan uca test (üç test JAR'ı için analiz → decompile → pom →
derleme → rapor) varsayılan olarak atlanır. İnternet bağlantısıyla şöyle çalıştırılır:

```bash
mvn verify -Dphoenix.it=true
```

Bu test her proje için boş bir geçici Maven deposu kullanır ve depo olarak Maven
Central'ı kullanır; yani Artifactory erişimini değil, akışın kendisini doğrular.
`fixture-simple.jar`'ın tamamen derlenmesi beklenir. Üç JAR için de raporun sınıf
sayısının yalnızca üst düzey uygulama sınıflarından oluştuğu kontrol edilir. Diğer
iki JAR derlenemezse raporun bunu ve elle incelenecek maddeleri listelemesi
kontrol edilir.

### Kaynak kod yapısı

```text
src/main/java/tr/ibb/phoenix/
├── analysis/   Bytecode analizi, kütüphane tanıma, pom üretimi, derleme ve raporlar
├── api/        REST uç noktaları (POST /analyze, POST /convert)
├── archive/    JAR içeriği, metadata, kaynaklar ve iç JAR taraması
├── cli/        Komut satırı argümanları ve ibb-phoenix komutunun çalıştırılması
├── decompile/  CFR ve Vineflower adaptörleri ile sonuç modelleri
├── upgrade/    Java dönüşümü (modül 2): iş ve depolama, zip açma, kaynak sürüm tespiti, kural motoru
└── web/        Thymeleaf web stüdyosu: sayfalar, iş yönetimi, SSE, ağaç, karşılaştırma

src/main/resources/
├── templates/  Thymeleaf sayfaları (index.html, studio.html, upgrade.html) ve parçaları (fragments/)
└── static/     css/phoenix.css, js/*.js ve vendor/highlight (yerel highlight.js 11.13.0)
```

### Akış

- `JarAnalysisService` analizi yönetir: JAR envanteri (`JarInspector`), sınıf bilgileri
  (`JarClassAnalyzer`, `ClassFileAnalyzer`), framework tespiti (`FrameworkDetector`),
  Maven bilgisi (`JarMetadataReader`) ve kütüphane kataloğu (`LibraryCatalogService`).
  Sonuç bir `JarAnalysisReport`'tur.
- `LibraryCatalogService` iç JAR'ları tarar (`NestedJarLibraryScanner`), paket adlarını
  koordinata eşler (`KnownLibraryCoordinateMapper`), Artifactory'de doğrular
  (`MavenArtifactRepositoryVerifier`) ve sonuçları birleştirir (`LibraryListMerger`).
- `LibraryVersionResolver`, sürümü eksik kütüphaneleri tamamlar: kesin sürümleri
  `DeclaredVersionReader` (uygulamanın `pom.xml`'i ve `Class-Path`), BOM sürümlerini
  `BomCatalog` (BOM'u indirir; parent, `import` ve `${...}` özelliklerini Maven gibi
  çözer) verir. İki sınıf da pom'ları `PomFile` ile okur; DOCTYPE ve dış varlıklar
  reddedilir.
- `ApplicationClassLocator`, JAR'daki hangi sınıfların uygulamaya ait olduğuna karar
  veren tek yerdir (Spring Boot yükleyicisi ve multi-release kopyaları dışarıda kalır).
  `JarInspector`, `JarClassAnalyzer` ve decompile girdisi bu kararı kullanır.
- `DecompilationWorkspace`, decompiler için geçici bir klasör hazırlar: yalnızca
  uygulama sınıflarını içeren bir mini-JAR ve referans olarak `BOOT-INF/lib` ile
  `WEB-INF/lib` kütüphaneleri. Klasör, hata olsa bile iş bitince
  (`try-with-resources`) silinir. Decompile hatalarında geçici yol yerine orijinal
  JAR'ın adı görünür.
- CFR ve Vineflower adaptörleri (`CfrDecompiler`, `VineflowerDecompiler`) yalnızca
  motora özel çeviri işini yapar. "JAR'da sınıf var mı?" ve "hangi `.java` dosyaları
  çıkmalıydı?" gibi motordan bağımsız kontroller ortak `ExpectedSources` sınıfındadır;
  böylece iki motor aynı ölçüyle değerlendirilir.
- `RecoveredProjectGenerator` tüm akışı çalıştırır: analiz, decompile
  (`DecompilerSelector` ile seçilen motor), kaynak kopyalama (`JarResourceExtractor`),
  `settings.xml` (`MavenSettingsWriter`), `pom.xml` ve `lib/`
  (`MavenProjectDescriptorGenerator`; orijinal pom'u `DeclaredVersionReader` okur,
  `MavenDependencyLister` Maven ile çözer, `MavenPomGenerator` yazar), derleme (`MavenProjectCompiler`, JDK seçimi `JdkLocator`) ve özet rapor
  (`ProjectSummaryReportGenerator`).
- CLI (`PhoenixCliRunner`) ve REST (`ConversionController`) aynı
  `RecoveredProjectGenerator`'ı kullanır; `AnalysisController` yalnızca analizi çalıştırır.
- Web stüdyosu (`web/` paketi) da aynı `RecoveredProjectGenerator`'ı kullanır.
  `RecoveryListener` ile her aşamanın başlangıcı, sonu ve Maven'ın satırları dinlenir
  (`MavenProjectCompiler` derleme günlüğünü 200 ms'de bir okur). `WebJobService` işleri
  arka planda çalıştırır, `WebJobStore` 1 saatlik geçmişi tutar, `WebJob` olayları
  `SseEmitter` ile tarayıcıya gönderir. `PhoenixWebController` sayfaları,
  `PhoenixWebJobController` JSON ve indirme uçlarını sunar.
- Stüdyo servisleri: `Scorecard` (3 kart, `ProjectSummaryReport`'tan),
  `ProjectTreeBuilder` ve `FileMarkers` (ağaç ve hata sayıları),
  `SourceCrossReferenceService` ("Nerede Kullanılmış?"), `DecompilerDiffService`
  (ikinci motor, sınıf değiştirme ve yeniden derleme), `DependencyTable` (Sekme 3),
  `BytecodeInspector` (Sekme 4), `ResolutionCenter` (Sekme 5), `ProjectFiles` (yol
  güvenliği). Java Yükseltme sayfasını `PhoenixWebController` sunar.
- Java dönüşümü (`upgrade/` paketi, yapım aşamasında): `UpgradeJobStore` işleri ve
  `before/`/`after/` klasörlerini tutar, `ProjectArchiveImporter` zip'i açar,
  `SourceReleaseDetector` kaynak sürümü okur (`SourceRelease`). `JavaUpgradeService` kuralları
  çalıştırır: `UpgradePlanner` adımları (`UpgradeStep`) çıkarır, `RuleRegistry` adım ve
  dönüşüm kurallarını (`UpgradeRule`) tutar, kurallar `UpgradeContext` alır ve `RuleResult`
  (notlar: `UpgradeNote`) döner, `JavaSources` Java dosyalarını JavaParser ile okuyup yazar.
  Uçları `web/PhoenixUpgradeController` sunar; uygun kurtarma işi kuralı
  `PhoenixWebController.upgradable` ile ortaktır. Dönüşümü başlatan uç henüz yoktur (13. adım).
- `ApiExceptionHandler` yalnızca `tr.ibb.phoenix.api` paketine uygulanır
  (`basePackages`), böylece REST hata cevapları Thymeleaf sayfalarını etkilemez.

### Test JAR'ları

Üç test JAR'ı da `fixtures/boot/` altındadır:

| JAR | İçerik |
|---|---|
| `fixture-simple.jar` | 6 sınıflık, bağımlılıksız Java 8 kütüphanesi. Kaynakları `fixtures/simple/src`. |
| `fixture-obfuscated.jar` | Aynı kütüphanenin ProGuard ile karıştırılmış hali. Ayarları `fixtures/simple/proguard`. |
| `fixture-boot.jar` | 3 endpoint'li Spring Boot 2.7 uygulaması (fat JAR). Kaynakları `fixtures/boot/src`. JAR'da 70 sınıf vardır ama yalnızca 2'si uygulamaya aittir; geri kalan 68'i Spring Boot yükleyicisidir ve projeye alınmaz. Beklenen sonuç `Compiled classes: 2/2`. |

Simple JAR'ı yeniden üretmek için (proje kökünde):

```bash
mkdir -p fixtures/simple/target/classes
javac --release 8 -d fixtures/simple/target/classes \
  $(find fixtures/simple/src/main/java -name '*.java')
jar --create --file fixtures/boot/fixture-simple.jar \
  -C fixtures/simple/target/classes .
```

Obfuscated JAR'ı yeniden üretmek için (simple JAR'dan üretilir):

```bash
sh fixtures/simple/proguard/build.sh
```

Spring Boot JAR'ı yeniden üretmek için:

```bash
mvn -f fixtures/boot/pom.xml package
cp fixtures/boot/target/fixture-boot.jar fixtures/boot/fixture-boot.jar
```
