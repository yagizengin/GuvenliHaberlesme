# Güvenli Haberleşme

Java ile yazılmış TCP sunucusu ve istemcisi. İstemci pencereden ya da terminalden kullanılır . Sunucu , güvenli modda her istemciyle ayrı bir oturum açar . Gelen metin ve PDF'leri çözüp alıcı için yeniden şifreler .

## Kurulum

JDK 25 ve Maven kullanın. Depo kökünden aşağıdaki komutları çalıştırın. `mvn -v` çıktısında Java 25 görünmeli. Sonraki komutlar da `guvenli-haberlesme` dizininde çalışır.

```sh
cd guvenli-haberlesme
mvn -v
mvn compile
```

## İstemci

Önce sunucuyu açın (aşağıdaki -Güvenli sunucu- bölümü) . İstemciler aynı bilgisayarda ya da aynı ağdaki başka bir bilgisayarda çalışabilir .

| Bilgisayar | Çalışacak program |
| --- | --- |
| 1. bilgisayar | Sunucu (`Main`) |
| 2. bilgisayar | İki istemci (`ClientWindow` ya da `ClientMain`) |

Proje iki bilgisayarda da derlenmelidir. İstemcide sunucu bilgisayarının IP adresi yazılır . Bağlantı kurulamazsa sunucu bilgisayarının güvenlik duvarında TCP 1881 portuna izin verin .




### Pencere (Swing)

```sh
java -cp target/classes com.ktu.haberlesme.client.ClientWindow
```

1. Sunucunun adresini yazın ya da "Sunucu bul" düğmesine basın. Port: 1881.
2. Bir kimlik yazın. Her kullanıcının kimliği farklı olmalıdır.
3. Bağlantı türünü seçin: RSA, DH, ECDH, ML-KEM ya da Şifresiz.
4. Alıcının kimliğini yazıp mesaj ya da PDF gönderin.

Şifreli bağlantıda mesaj veya PDF alıcıya ulaşınca "iletildi" yazar. Gelen PDF dosyaları kullanıcı klasöründeki `gelen-pdf` içine kaydedilir. Bu klasör pencereden değiştirilebilir.

### Terminal

```sh
java -cp target/classes com.ktu.haberlesme.client.ClientMain
```

Adres, port, kimlik ve bağlantı türü sorulur. Mesaj göndermek için `alıcı|mesaj`, çıkmak için `/quit` yazın. PDF yalnızca pencereden gönderilir.

### Şifresiz mod

Sunucuyu aşağıdaki komutla açın, istemcide "Şifresiz" seçin. İki tarafın modu aynı değilse bağlantı reddedilir.

```sh
java -cp target/classes com.ktu.haberlesme.server.Main --mode=plain
```

## Güvenli sunucu

```sh
java -cp target/classes com.ktu.haberlesme.server.Main --mode=secure
```

Sunucu varsayılan olarak güvenli modda başlar.

Sunucu kimliği sertifikayla doğrulanmaz. Uygulamayı kontrollü bir ağda kullanın. Sunucu, güvenli modda doğrulanmış PDF'leri diske şifresiz kaydeder.

| JVM seçeneği | İşlev |
| --- | --- |
| `-Dlog.trace=true` | Parça ilerlemesini konsolda gösterir. |
| `-Dpdf.directory=klasör` | Doğrulanan güvenli PDF'lerin saklandığı dizini değiştirir. Varsayılan dizin `~/.guvenli-haberlesme/received/`. |
| `-Dpdf.idleTimeoutMillis=120000` | Yarım PDF yüklemesinin boşta kalabileceği süreyi belirler. |

JVM seçeneklerini `java` ile `-cp` arasına yazın. Sunucu metni ekrana yazar. Standart çıktıyı dosyaya yönlendirirseniz mesaj içeriği de kaydedilir.

## Manuel AES

AES-128 kütüphanesiz yazıldı : S-box , anahtar genişletme , tur işlemleri , CBC ve PKCS#7 .  Kodlar `src/main/java/com/ktu/haberlesme/aes` içindedir . Testler sonucu FIPS-197 örnekleriyle ve JDK AES ile karşılaştırır .

```sh
mvn "-Dtest=Aes*Test" test
```

## Anahtar değişimi ölçümü

Sunucuyu 1. bilgisayarda güvenli modda açın. 2. bilgisayarda aşağıdaki komutu çalıştırın. `SUNUCU_IP` yerine 1. bilgisayarın IP adresini yazın.

```sh
java -cp target/classes com.ktu.haberlesme.benchmark.HandshakeBenchmark SUNUCU_IP 1881 olcum.csv
```

Araç RSA, DH, ECDH ve ML-KEM'in her biri için önce 10 ısınma bağlantısı açar, sonra 10 ölçüm yapar. İstemcinin anahtar üretim süresini, el sıkışma süresini ve gönderilip alınan bayt sayısını ölçer. Ortalamaları ekrana, her ölçümü CSV dosyasına yazar. Aynı adda bir dosya varsa ölçüm başlamaz. Sunucunun anahtar üretim süresi sunucu çıktısında `serverGenerationNanos` olarak görünür.

## Doğrulama

`mvn test` birim testlerini çalıştırır. Test dosyalarının bulunduğu çalışma kopyasında yerel TCP testlerini de çalıştırmak için aşağıdaki komutu kullanın.

```sh
mvn "-Dtest=*Test,*IT" test
```

[Protokol ve istemciye yönelik bayt düzeni](guvenli-haberlesme/PROTOCOL.md) · [Anahtar değişimi ve test vektörleri](guvenli-haberlesme/KEY_EXCHANGE.md)
