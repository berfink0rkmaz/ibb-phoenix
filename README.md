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
5. [Üretilen proje ve raporlar](#üretilen-proje-ve-raporlar)
6. [Artifactory ve settings.xml](#artifactory-ve-settingsxml)
7. [Ayarlar](#ayarlar)
8. [Neler yapabilir](#neler-yapabilir)
9. [Neler yapamaz](#neler-yapamaz)
10. [Sorun giderme](#sorun-giderme)
11. [Geliştiriciler için](#geliştiriciler-için)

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

## Gereksinimler

- **Java 21 veya üzeri** (`java -version` ile kontrol et)
- **Maven 3.6.3 veya üzeri**, `PATH` üzerinde (`mvn -v` ile kontrol et).
  Araç, ürettiği projeyi derlemek için de Maven'ı kullanır.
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
5. `pom.xml`, `settings.xml` ve README yazar.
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

## Üretilen proje ve raporlar

`--output` klasörüne (veya `/convert` zip'ine) şu yapı yazılır:

```text
proje/
├── pom.xml                  Maven tanımı: Java sürümü ve bağımlılıklar
├── settings.xml             Maven'ı kurum Artifactory'sine yönlendiren ayar
├── .mvn/maven.config        Maven'ın settings.xml'i otomatik kullanmasını sağlar
├── src/main/java/           Decompile edilmiş Java kaynakları
├── src/main/resources/      JAR'daki yml, properties, xml vb. dosyalar
├── lib/                     Artifactory'de bulunamayan kütüphanelerin JAR'ları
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
- Elle incelenmesi gerekenler: decompile hataları, derleme hataları (dosya,
  satır ve neden), kaynak dosyası hiç üretilemeyen sınıflar ve kütüphane sorunları.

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
| **belirsiz** | Bağlantı hatası, zaman aşımı, `401` gibi başka bir cevap, ya da kütüphanenin Maven koordinatı bulunamadı | `pom.xml`'e eklenmez; `summary-report.md`'de "durumu doğrulanamayan kütüphaneler" altında listelenir. |

"Belirsiz" ile "bulunamadı" bilerek ayrı tutulur: depoya ulaşılamaması, kütüphanenin
depoda olmadığı anlamına gelmez.

"Belirsiz" iki farklı nedenden olabilir. `summary-report.md`'nin "Elle incelenmesi
gerekenler" bölümü hangisi olduğunu yazar:

| Mesaj | Anlamı | Ne yapılmalı |
|---|---|---|
| `Maven koordinatı bulunamadı; depoda aranamadı.` | JAR'da `pom.properties` yok ve paket tablosunda karşılığı yok; depoya **hiç istek atılmadı**. Örnek: `tomcat-embed-core`, `spring-jcl`. | `groupId` ve `artifactId`'yi elle belirle. |
| `Sürümü bilinmediği için depoda aranamadı` | Kütüphane yalnızca paket adından tanındı, sürümü yok. | Sürümü elle belirle. |
| `Depodan net cevap alınamadı (neden)` | Depoya istek atıldı ama `200` veya `404` dönmedi (bağlantı hatası, zaman aşımı, `401` vb.). | Ağ, VPN ve depo yetkisini kontrol et. |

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

## Ayarlar

Ayarlar komut satırında `--ad=değer` biçiminde verilir. Sunucu modunda da aynı
şekilde, sunucuyu başlatırken eklenir.

| Ayar | Varsayılan | Açıklama |
|---|---|---|
| `phoenix.decompiler` | `cfr` | Decompiler: `cfr` veya `vineflower`. |
| `phoenix.artifactory.base-url` | `http://sdlc2:8282/artifactory/repo` | Kütüphane doğrulaması ve üretilen `settings.xml` için depo adresi. |
| `phoenix.project-build.timeout-seconds` | `180` | Üretilen projenin derlenmesi için süre sınırı (saniye). |
| `phoenix.maven.executable` | Windows'ta `mvn.cmd`, diğerlerinde `mvn` | Maven `PATH`'te değilse tam yolu verilir. |
| `phoenix.maven.local-repository` | (boş) | Verilirse üretilen proje bu yerel Maven deposunu kullanır (testler için). |
| `phoenix.mode` | (boş) | `server` verilirse REST sunucusu başlar. |
| `server.port` | `8080` | Sunucu portu. |
| `spring.servlet.multipart.max-file-size` | `200MB` | REST ile yüklenebilecek en büyük dosya. `max-request-size` ile birlikte değiştirilmelidir. |

## Neler yapabilir

- **JAR içeriğini listeler:** sınıflar, kaynak dosyalar ve `META-INF` girdileri.
- **Bytecode analizi yapar:** Her sınıfın Java sürümünü (örneğin major 52 → Java 8),
  annotation'larını ve kullandığı dış paketleri çıkarır. JDK paketleri (`java.*`,
  `javax.swing` vb.) dış paket sayılmaz. Sınıflar JVM'e yüklenmez, yani JAR'daki
  kod hiçbir zaman çalıştırılmaz.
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
  (örneğin `org.springframework.web.servlet` → `spring-webmvc`).
- **Decompile eder:** CFR veya Vineflower ile. Decompiler'a yalnızca uygulama
  sınıfları (iç sınıflar dahil) verilir; `BOOT-INF/lib` ve `WEB-INF/lib` altındaki
  kütüphaneler decompile edilmez, yalnızca generic tiplerin ve lambda'ların doğru çözülmesi için
  referans olarak verilir. Çevrilemeyen sınıfları gizlemez, raporlar.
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
  tasarlandı. `pom.xml`'deki Java sürümü JAR'dan okunur; güncel JDK'lar en düşük Java 8
  hedefini desteklediği için daha eski JAR'larda derleme "release version not
  supported" hatası verir. Gerekirse `pom.xml`'deki `maven.compiler.release` değeri
  elle `8` yapılabilir.
- **Birden fazla Java sürümü içeren (multi-release) JAR'larda yalnızca temel sürüm
  kurtarılır.** Bir sınıfın hem kökte hem `META-INF/versions/<sürüm>/` altında kopyası
  varsa kökteki kullanılır; sürüme özel kopyalar projeye alınmaz ve
  `summary-report.md`'de kaç kopyanın alınmadığı yazılır. Yalnızca sürüm klasöründe
  olan bir sınıf en düşük sürümden alınır. `pom.xml`'deki Java sürümü temel sınıflara
  göre belirlenir.
- **WAR dosyaları desteklenmez.** Araç JAR dosyaları için tasarlandı; `WEB-INF/classes`
  altındaki sınıflar doğru eşleştirilmez.
- **Maven koordinatı bulunamayan kütüphaneler pom'a girmez.** İçinde
  `pom.properties` olmayan ve paket tablosunda karşılığı bulunmayan kütüphaneler
  (örneğin `tomcat-embed-core`) "belirsiz" kalır. Aynısı, içine başka kütüphane
  gömülmüş ve kendi `pom.properties`'i net olarak bulunamayan kütüphaneler için de
  geçerlidir. "Belirsiz" kütüphaneler `lib/` klasörüne de kopyalanmaz; onları kullanan
  sınıflar derlenmez ve raporda listelenir.
- **Yalnızca paket adından tespit edilen kütüphanelerin sürümü bilinmez.**
  Bunlar raporda görünür ama `pom.xml`'e eklenmez.
- **Artifactory kimlik doğrulaması desteklenmez.** Depo kullanıcı adı/şifre isterse
  doğrulama "belirsiz" sonuç verir ve üretilen `settings.xml`'e `<servers>`
  bölümünün elle eklenmesi gerekir.
- **Proje çalıştırılabilir bir JAR üretmez.** Üretilen `pom.xml` derleme içindir;
  Spring Boot uygulamaları için `spring-boot-maven-plugin` elle eklenmelidir.

## Sorun giderme

| Mesaj veya durum | Nedeni ve çözümü |
|---|---|
| `ibb-phoenix.jar was not found. Run "mvn package" first.` | Araç henüz derlenmemiş. Proje kökünde `mvn package` çalıştır. |
| `Error: Output directory is not empty: ...` | `--output` klasörü dolu. Boş veya hiç olmayan bir klasör adı ver. |
| `Settings must use --name=value form` | Ayar eşittir işaretsiz yazılmış. `--phoenix.decompiler cfr` yerine `--phoenix.decompiler=cfr` yaz. |
| `Build status: START_FAILED` | Maven bulunamadı. `mvn -v` çalışıyor mu kontrol et, ya da `--phoenix.maven.executable=/tam/yol/mvn` ver. |
| `Build status: TIMED_OUT` | Derleme 180 saniyeyi aştı (genellikle yavaş ağ). `--phoenix.project-build.timeout-seconds=600` ile süreyi uzat. |
| Analiz çok uzun sürüyor, raporda `Depodan net cevap alınamadı` | Artifactory'ye ulaşılamıyor. Kurum ağına veya VPN'e bağlan, ya da [kurum ağı dışında denemek](#kurum-ağı-dışında-denemek) bölümüne bak. |
| Raporda `Maven koordinatı bulunamadı; depoda aranamadı.` | Ağ sorunu değil. Kütüphanenin `groupId`/`artifactId`'si bulunamadığı için depoya hiç sorulmadı. Ayrıntısı [Artifactory ve settings.xml](#artifactory-ve-settingsxml) bölümünde. |
| IntelliJ bağımlılıkları indiremiyor | [settings.xml](#2-üretilen-projenin-derlenmesi-settingsxml) bölümündeki IntelliJ ayarını yap. |
| `curl: showing headers and --remote-header-name cannot be combined` | `-i` ile `-J` birlikte kullanılamaz. Başlıklar için `-D -` kullan. |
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
└── decompile/  CFR ve Vineflower adaptörleri ile sonuç modelleri
```

### Akış

- `JarAnalysisService` analizi yönetir: JAR envanteri (`JarInspector`), sınıf bilgileri
  (`JarClassAnalyzer`, `ClassFileAnalyzer`), framework tespiti (`FrameworkDetector`),
  Maven bilgisi (`JarMetadataReader`) ve kütüphane kataloğu (`LibraryCatalogService`).
  Sonuç bir `JarAnalysisReport`'tur.
- `LibraryCatalogService` iç JAR'ları tarar (`NestedJarLibraryScanner`), paket adlarını
  koordinata eşler (`KnownLibraryCoordinateMapper`), Artifactory'de doğrular
  (`MavenArtifactRepositoryVerifier`) ve sonuçları birleştirir (`LibraryListMerger`).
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
  `pom.xml` ve `lib/` (`MavenProjectDescriptorGenerator`), `settings.xml`
  (`MavenSettingsWriter`), derleme (`MavenProjectCompiler`) ve özet rapor
  (`ProjectSummaryReportGenerator`).
- CLI (`PhoenixCliRunner`) ve REST (`ConversionController`) aynı
  `RecoveredProjectGenerator`'ı kullanır; `AnalysisController` yalnızca analizi çalıştırır.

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
