# Güvenli Haberleşme

Java ile yazılmış TCP sunucusu ve konsol istemcisi. Sunucu, güvenli modda her istemciyle ayrı bir oturum kurar. Gelen metin ve PDF'leri çözüp alıcı için yeniden şifreler.

## Kurulum

JDK 25 ve Maven kullanın. Depo kökünden aşağıdaki komutları çalıştırın. `mvn -v` çıktısında Java 25 görünmeli. Sonraki komutlar da `guvenli-haberlesme` dizininde çalışır.

```sh
cd guvenli-haberlesme
mvn -v
mvn compile
```

## Mevcut konsol istemcisiyle sohbet

Sunucu bilgisayarında TCP 1881 portunda şifresiz modu başlatın.

```sh
java -cp target/classes com.ktu.haberlesme.server.Main --mode=plain
```

İkinci bilgisayarda projeyi aynı şekilde derleyin. İki ayrı terminalde aşağıdaki komutu çalıştırın.

```sh
java -cp target/classes com.ktu.haberlesme.client.ClientMain
```

Sunucunun IP adresini ve portunu girin. Aynı makinede deniyorsanız `127.0.0.1` kullanabilirsiniz. İki farklı kullanıcı adı seçin. Mesaj göndermek için `alıcı|mesaj`, çıkmak için `/quit` yazın.

## Güvenli sunucu

```sh
java -cp target/classes com.ktu.haberlesme.server.Main --mode=secure
```

Sunucu varsayılan olarak güvenli modda başlar. Mevcut konsol istemcisi yalnızca şifresiz metin destekler.

Sunucu kimliği sertifikayla doğrulanmaz. Uygulamayı kontrollü bir ağda kullanın. Sunucu, güvenli modda doğrulanmış PDF'leri diske şifresiz kaydeder.

| JVM seçeneği | İşlev |
| --- | --- |
| `-Dlog.trace=true` | Parça ilerlemesini konsolda gösterir. |
| `-Dpdf.directory=klasör` | Doğrulanan güvenli PDF'lerin saklandığı dizini değiştirir. Varsayılan dizin `~/.guvenli-haberlesme/received/`. |
| `-Dpdf.idleTimeoutMillis=120000` | Yarım PDF yüklemesinin boşta kalabileceği süreyi belirler. |

JVM seçeneklerini `java` ile `-cp` arasına yazın. Sunucu metni ekrana yazar. Standart çıktıyı dosyaya yönlendirirseniz mesaj içeriği de kaydedilir.

## Doğrulama

`mvn test` birim testlerini çalıştırır. Test dosyalarının bulunduğu çalışma kopyasında yerel TCP testlerini de çalıştırmak için aşağıdaki komutu kullanın.

```sh
mvn "-Dtest=*Test,*IT" test
```

[Protokol ve istemciye yönelik bayt düzeni](guvenli-haberlesme/PROTOCOL.md) · [Anahtar değişimi ve test vektörleri](guvenli-haberlesme/KEY_EXCHANGE.md)
