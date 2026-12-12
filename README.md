# ibb-phoenix

`ibb-phoenix`, kaynak kodu bulunmayan Java JAR dosyalarını inceleyip yeniden
oluşturulabilir bir Maven projesine dönüştürmek için geliştirilen bir araçtır.
Proje şu anda analiz, bytecode inceleme, decompile ve bağımlılık tanıma
bileşenlerini içeriyor. Uçtan uca proje üretimi, CLI ve REST arayüzü henüz
uygulanmadı.

Decompile edilmiş kod, özgün kaynak kodun birebir kopyası değildir. Yorumlar,
özgün değişken adları ve bazı yapı bilgileri kaybolabilir. Araç başarılı,
kısmen başarılı ve başarısız sonuçları sınıf bazında raporlar.

## Gereksinimler

- Java 21 veya üzeri
- Maven 3.6.3 veya üzeri

## Derleme ve testler

Proje kök dizininde çalıştırın:

```bash
mvn verify
```

Bu komut projeyi derler, otomatik testleri çalıştırır ve Spring Boot JAR’ını
`target/` dizinine üretir.

## Şu anda bulunan özellikler

- **JAR envanteri:** Sınıf dosyalarını, kaynakları ve `META-INF` girdilerini listeler.
- **Bytecode analizi:** Sınıf adını, Java bytecode sürümünü, anotasyonları ve
  sınıfların başvurduğu dış paketleri çıkarır.
- **Kütüphane tanıma:** Paket adlarını bilinen framework ve Maven koordinatı
  eşleştirmeleriyle karşılaştırır. Bilinmeyen paketler otomatik olarak bir
  kütüphaneye atanmaz.
- **JAR metadata okuma:** Manifest bilgilerini ve mevcutsa
  `META-INF/maven/**/pom.properties` içindeki Maven koordinatlarını okur.
- **Decompile:** CFR ve Vineflower motorlarını destekler. Varsayılan motor
  `src/main/resources/application.properties` dosyasındaki
  `phoenix.decompiler=cfr` ayarıyla seçilir. Çıktılar verilen proje dizininin
  `src/main/java` klasörüne yazılır.
- **Kaynakları çıkarma:** Uygulama kaynaklarını üretilen projenin
  `src/main/resources` klasörüne kopyalar.
- **Spring Boot JAR’larını inceleme:** `BOOT-INF/lib` ve `WEB-INF/lib`
  altındaki iç JAR’ların metadata ve paket adlarını tarar.
- **Artifactory kontrolü:** Koordinatı bilinen iç JAR’ların JFrog deposunda
  aynı sürümdeki `.jar` dosyasını kontrol eder. `404` sonucu “bulunamadı”;
  bağlantı veya başka HTTP sorunları “belirsiz” olarak değerlendirilir. Depo adresi
  `phoenix.artifactory.base-url` ayarıyla değiştirilebilir; varsayılan adres
  kurum içi ağ içindir.

Bu özellikler şu an Java bileşenleri olarak kullanılabilir; henüz tek bir
kullanıcı komutuyla çalışan analiz ve proje üretim akışı sunulmamaktadır.

## Kaynak kod yapısı

```text
src/main/java/tr/ibb/phoenix/
├── analysis/   Bytecode analizi, kütüphane tanıma ve analiz raporları
├── archive/    JAR içeriği, metadata, kaynaklar ve iç JAR taraması
└── decompile/  CFR ve Vineflower adaptörleri ile sonuç modelleri
```

## Analiz akışı

`JarAnalysisService`, JAR envanterini (`JarInspector`), sınıf bilgilerini
(`JarClassAnalyzer` ve `ClassFileAnalyzer`), bilinen kütüphaneleri
(`FrameworkDetector`) ve JAR metadata’sını (`JarMetadataReader`) bir araya
getirerek `JarAnalysisReport` üretir. Decompile ve kaynak çıkarma işlemleri
şimdilik bu rapor akışından ayrı bileşenlerdir.

## Test JAR’ları

`fixtures/` altında farklı senaryolar için örnek JAR’lar bulunur:

- `fixtures/simple/simple.jar`: Bağımlılıksız Java 8 örneği.
- `fixtures/simple/obfuscated.jar`: ProGuard ile karartılmış örnek.
- `fixtures/boot/fixture-boot.jar`: İçinde `BOOT-INF/lib` bağımlılıkları ve
  Maven metadata’sı bulunan Spring Boot fat JAR’ı.

Simple fixture’ı yeniden oluşturmak için proje kökünde:

```bash
mkdir -p fixtures/simple/target/classes
javac --release 8 -d fixtures/simple/target/classes \
  $(find fixtures/simple/src/main/java -name '*.java')
jar --create --file fixtures/simple/simple.jar \
  -C fixtures/simple/target/classes .
```

Obfuscated fixture’ı oluşturmak için:

```bash
sh fixtures/simple/proguard/build.sh
```

Spring Boot fixture’ını yeniden oluşturup sabit test kopyasını güncellemek için:

```bash
mvn -f fixtures/boot/pom.xml package
cp fixtures/boot/target/fixture-boot.jar fixtures/boot/fixture-boot.jar
```
