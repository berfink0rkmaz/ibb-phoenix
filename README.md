# İBB-Phoenix

İBB-Phoenix, kaynak kodu bulunmayan Java JAR dosyalarını analiz ederek yeniden
düzenlenebilir bir Maven projesi üretmeyi amaçlayan bir araçtır. Decompiler
çıktısı özgün kaynak kodun birebir kopyası değildir; yorumlar ve bazı adlar
kaybolabilir. Sonuçlar başarı ve elle düzeltme gereksinimlerini açıkça raporlar.

## Gereksinimler

- Java 21 veya üzeri
- Maven 3.6.3 veya üzeri

## Derleme ve doğrulama

```bash
mvn verify
```

## Proje durumu

İlk aşamada Spring Boot ve Maven proje iskeleti kurulmuştur. JAR analizi,
decompile ve proje üretim akışları sonraki adımlarda eklenecektir.
