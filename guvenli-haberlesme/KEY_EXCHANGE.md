# Anahtar paylaşımı

**Son güncelleme:** 10 Aralık 2026

Bu belge `com.ktu.haberlesme.crypto` sınıflarının sunucu ve istemcide v2 protokolüne nasıl bağlanacağını anlatır. Tür kodları ve yöntem kimlikleri bu belgede önerilen değerlerdir. `MessageType` içine eklenmeden önce Yağız ve Resul ile kesinleştirilir.

## Kapsam

- Güvenli modda her istemci bağlantısı için ayrı bir **AES-128** anahtarı kurulur. Uygulama verisini manuel AES şifreler.
- RSA-2048, DH-2048, ECDH (P-256) ve ML-KEM-768 yalnızca bu 16 baytlık anahtarı iki uca ulaştırmak için kullanılır.
- Bu sürümde **HMAC kullanılmaz.** `SessionKeys` yalnızca 16 baytlık AES anahtarını tutar. Kayıt bütünlüğü sonradan eklenecekse doğrulama anahtarı da `SessionKeys` içine eklenir.

## Sınıflar

| Sınıf | Görevi |
| --- | --- |
| `RsaKeyExchange`, `DhKeyExchange`, `EcdhKeyExchange`, `MlKemKeyExchange` | Yönteme özel anahtar üretimi, açık anahtar okuma ve doğrulama, anahtar türetme. |
| `KeyUtils` | AES anahtarı üretimi ve DH, ECDH, ML-KEM için HKDF-SHA256 ile 16 bayt türetme. |
| `KeyExchange` | Dört yöntemin el sıkışma sırasını yürüten arayüz. Soketi ve `MessageType`'ı bilmez, mesajları `KeyExchange.Channel` üzerinden yollar. |
| `SessionKeys` | Bir bağlantının sonuç anahtarı. Yöntemi ve 16 baytı tutar. |
| `KeyExchangeMetrics` | Ölçüm örnekleri ve 10 ölçümün ortalaması. `Method` sıralaması da buradadır. |

### `KeyExchange`

```java
KeyExchange exchange = KeyExchange.forMethod(KeyExchangeMetrics.Method.ECDH);
SessionKeys keys = exchange.establishServer(channel); // sunucuda
SessionKeys keys = exchange.establishClient(channel); // istemcide
```

- `forMethod(Method)` dört yöntemden birini döndürür. Uygulamalar durum tutmaz, her çağrı yeni anahtar malzemesi üretir.
- `establishServer(Channel)` ve `establishClient(Channel)` el sıkışma bitene kadar bloklar. Hata durumunda `GeneralSecurityException` veya `IOException` atar.
- `Channel` iki metot içerir: `send(Step, byte[])` ve `receive(Step expected)`. `Step.PUBLIC` açık anahtarı, `Step.DATA` şifreli AES anahtarını veya kapsülü belirtir. Beklenen adım gelmezse `receive` `ProtocolException` atar.

### `SessionKeys`

- `aesKey()` manuel AES'e verilecek 16 baytın kopyasını döndürür.
- `aesSecretKey()` aynı anahtarı JDK `Cipher` karşılaştırması için `SecretKey` olarak verir.
- `method()` anahtarın hangi yöntemle kurulduğunu söyler.
- `destroy()` bağlantı kapanınca baytları sıfırlar. Sonraki erişim `IllegalStateException` atar. `toString()` anahtarı yazmaz.

## Çerçeveler

Çerçeveler v2 biçimini kullanır: `4 bayt uzunluk | 1 bayt sürüm (2) | 1 bayt tür | içerik`.

| Kod | Tür | Yön | İçerik |
| ---: | --- | --- | --- |
| 11 | `KEY_START` | İstemci → sunucu | Yöntem kimliği, 1 bayt |
| 12 | `KEY_PUBLIC` | İki yönde | X.509 kodlu açık anahtar (`getPublic().getEncoded()`) |
| 13 | `KEY_DATA` | İstemci → sunucu | RSA-OAEP ile şifreli AES anahtarı veya ML-KEM kapsülü |
| 14 | `KEY_READY` | Sunucu → istemci | Anahtar onay etiketi, 16 bayt |

| Kimlik | Yöntem | `KeyExchangeMetrics.Method` |
| ---: | --- | --- |
| 1 | RSA-2048 | `RSA_2048` |
| 2 | DH-2048 (RFC 3526 Grup 14) | `DH_2048` |
| 3 | ECDH P-256 (`secp256r1`) | `ECDH` |
| 4 | ML-KEM-768 | `ML_KEM_768` |

`KEY_START` için örnek, ECDH seçimi: `00 00 00 03 02 0B 03`.

### Bağlantı akışı

1. Bağlantı mevcut `HELLO` / `WELCOME` akışıyla başlar. Güvensiz modda şifresiz akış sürer.
2. Güvenli modda istemci `KEY_START` ile yöntem kimliğini gönderir.
3. Seçilen yönteme göre `KEY_PUBLIC` ve `KEY_DATA` çerçeveleri aşağıdaki sırayla taşınır.
4. Sunucu anahtarı elde edince `KEY_READY` gönderir. İstemci etiketi doğrulamadan güvenli veri göndermez. Sunucu da `KEY_READY` göndermeden o bağlantıdan gelen `TEXT` ve `FILE_*` çerçevelerini kabul etmez.
5. Desteklenmeyen yöntem, yöntem uyuşmazlığı veya geçersiz veri `ERROR` ile bildirilir ve bağlantı kapanır. Yöntem değiştirmek için yeni bağlantı açılır.

| Yöntem | 1. sunucu → istemci | 2. istemci → sunucu | Anahtar |
| --- | --- | --- | --- |
| RSA-2048 | `KEY_PUBLIC` RSA açık anahtarı, 294 bayt | `KEY_DATA` OAEP-SHA256 ile şifreli AES anahtarı, 256 bayt | İstemci `KeyUtils.generateAesKey()` ile üretir, sunucu `decryptAesKey` ile açar. |
| DH-2048 | `KEY_PUBLIC` DH açık anahtarı, 556–557 bayt | `KEY_PUBLIC` DH açık anahtarı, 556–557 bayt | İki uç `deriveAesKey` ile HKDF-SHA256 üzerinden türetir. |
| ECDH | `KEY_PUBLIC` EC açık anahtarı, 91 bayt | `KEY_PUBLIC` EC açık anahtarı, 91 bayt | İki uç `deriveAesKey` ile HKDF-SHA256 üzerinden türetir. |
| ML-KEM-768 | `KEY_PUBLIC` ML-KEM açık anahtarı, 1206 bayt | `KEY_DATA` kapsül, 1088 bayt | İstemci `encapsulate`, sunucu `decapsulate` sonrası HKDF-SHA256. |

Boyutlar JDK 25 üzerinde X.509 kodlamasıyla ölçüldü ve çerçeve başlığını içermez. DH açık anahtarı p ve g parametrelerini de taşıdığı için ham 256 baytlık değerden büyüktür. Bu fark rapordaki bayt karşılaştırmasında belirtilir.

### `KEY_READY` etiketi

```text
etiket = HMAC-SHA256(anahtar = aesKey, mesaj = "KEY_READY" || yöntem kimliği) ilk 16 bayt
```

`"KEY_READY"` ASCII baytlarıdır, yöntem kimliği tek bayttır. İstemci aynı değeri kendi anahtarıyla hesaplar ve `MessageDigest.isEqual` ile karşılaştırır. Eşleşmezse `ERROR` içinde `KEY_CONFIRM_FAILED` gönderir ve bağlantıyı kapatır. Etiket anahtarı açığa çıkarmaz, yalnızca iki ucun aynı anahtara sahip olduğunu gösterir. Sunucunun açık anahtarının gerçekten sunucuya ait olduğunu kanıtlamaz.

## Sunucu ve istemcide kullanım

`Channel`, `Step.PUBLIC` adımını `KEY_PUBLIC`, `Step.DATA` adımını `KEY_DATA` çerçevesine eşler. Aşağıdaki sınıf entegrasyonda yazılacak örnektir. `MessageType` içine 11–14 kodları eklendikten sonra derlenir.

```java
final class FrameChannel implements KeyExchange.Channel {
    private final DataInputStream in;
    private final DataOutputStream out;

    FrameChannel(DataInputStream in, DataOutputStream out) {
        this.in = in;
        this.out = out;
    }

    @Override
    public void send(KeyExchange.Step step, byte[] payload) throws IOException {
        MessageType type = step == KeyExchange.Step.PUBLIC
            ? MessageType.KEY_PUBLIC : MessageType.KEY_DATA;
        FrameCodec.write(out, new Frame(type, payload));
    }

    @Override
    public byte[] receive(KeyExchange.Step expected) throws IOException {
        Frame frame = FrameCodec.read(in);
        if (frame == null) throw new EOFException("Connection closed during key exchange");
        MessageType type = expected == KeyExchange.Step.PUBLIC
            ? MessageType.KEY_PUBLIC : MessageType.KEY_DATA;
        if (frame.type() != type) throw new ProtocolException("Expected " + type);
        return frame.payload();
    }
}
```

### Sunucu, `ClientHandler`

`WELCOME` sonrasında `KEY_START` gelirse:

```java
Method method = methodFromId(frame.payload());       // 1..4, aksi halde UNSUPPORTED_KEY_METHOD
SessionKeys keys = KeyExchange.forMethod(method)
    .establishServer(new FrameChannel(reader, writer));
this.sessionKeys = keys;                             // bağlantı boyunca bu işleyicide kalır
send(new Frame(MessageType.KEY_READY, confirmTag(keys)));
```

- `GeneralSecurityException` alınırsa `ERROR` içinde `KEY_EXCHANGE_FAILED` gönderilir ve bağlantı kapanır.
- A'dan gelen veri A'nın `SessionKeys` nesnesiyle çözülür, B'ye gitmeden önce B'nin nesnesiyle şifrelenir.
- Bağlantı kapanırken `sessionKeys.destroy()` çağrılır.

### İstemci, `TcpClient`

```java
clientId = register(id);
if (secure) {
    send(new Frame(MessageType.KEY_START, new byte[] {methodId}));
    SessionKeys keys = KeyExchange.forMethod(method)
        .establishClient(new FrameChannel(in, out));
    Frame ready = FrameCodec.read(in);
    if (ready == null || ready.type() != MessageType.KEY_READY
            || !MessageDigest.isEqual(ready.payload(), confirmTag(keys))) {
        throw new ProtocolException("KEY_CONFIRM_FAILED");
    }
    this.sessionKeys = keys;
}
startReader();
```

- **El sıkışma `startReader()` çağrısından önce bitmelidir.** Okuma iş parçacığı önce başlarsa `KEY_PUBLIC` ve `KEY_READY` çerçevelerini o tüketir ve el sıkışma kilitlenir.
- Soketler `setTcpNoDelay(true)` ile açılmalı ve çıkış akışı `new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()))` olmalıdır. `FrameCodec.write` her çerçeveyi dört ayrı yazmayla gönderir ve sonunda `flush()` çağırır. Tampon olmadan bu yazmalar ayrı TCP segmentlerine bölünebilir ve Nagle ile gecikmeli ACK birleşince her turda onlarca milisaniye yapay gecikme oluşur. Bu durum hem süre ölçümünü hem Wireshark'taki paket sayısını bozar.

## Bozuk veri ve anahtar onayı

`src/test` altındaki testler, yolda tek bir bit değiştirildiğinde ne olduğunu gösterir.

| Bozulan mesaj | Sonuç |
| --- | --- |
| RSA `KEY_DATA` | Sunucu OAEP hatasıyla reddeder. |
| ECDH açık anahtarı | Nokta eğri üzerinde olmadığı için reddedilir. |
| RSA açık anahtarı | İstemcide hata oluşmayabilir. İstemci bozuk anahtarla şifreler, hata ancak sunucu açarken çıkar. |
| DH açık anahtarı | Değer yarı olasılıkla yine geçerli alt grupta kalır. Hata olmadan iki uç farklı anahtar türetir. |
| ML-KEM açık anahtarı veya kapsülü | Hata olmaz. ML-KEM "implicit rejection" uygular, sunucu farklı bir anahtar türetir. |

Bu yüzden el sıkışmanın başarılı sayılması için yalnızca istisna olmaması yetmez. **`KEY_READY` etiketinin doğrulanması zorunludur.** Etiket yoksa uyuşmazlık ancak ilk şifreli mesaj çözülemediğinde fark edilir.

Bu belgedeki akış ortadaki adam saldırısını engellemez. Saldırgan iki uçla ayrı ayrı anahtar kurabilir. Açık anahtarın kime ait olduğunu doğrulama ayrı bir adımdır ve raporda sınırlama olarak belirtilir.

## Ölçümler

`KeyExchangeMetrics.Sample` için süreler nanosaniye cinsinden kaydedilir. Anahtar üretimine hangi işlemlerin dahil edildiği belirtilir. Ağ üzerindeki değişim süresi, istemcide `KEY_START` gönderiminden `KEY_READY` doğrulamasına kadar ölçülür.

Uygulama baytları hesaplanırken iki yöndeki anahtar paylaşımı çerçeveleri sayılır. v2'de her çerçeve, içerik boyutuna ek olarak 6 bayt başlık taşır. TCP/IP başlıkları bu sayıya dahil değildir. Ağ paket boyutu Wireshark ile ayrıca ölçülür. Her yöntem için 10 örnek `averageOfTen` metoduna verilir.

## Testler

```text
cd guvenli-haberlesme
mvn test
```

`KeyExchangeTest` dört yöntemde iki ucun aynı 16 baytı ürettiğini, her bağlantının yeni anahtar aldığını ve bozuk mesajın hiçbir zaman eşleşen anahtarla bitmediğini dener. `KeyHelpersTest` yanlış boyutlu, yanlış gruplu veya bozuk girdilerin reddedildiğini, `SessionKeysTest` anahtarın kopyalanmasını ve silinmesini dener.
