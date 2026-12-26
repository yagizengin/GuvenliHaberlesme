# Anahtar paylaşımı

**Son güncelleme:** 26 Aralık 2026

Bu belge `com.ktu.haberlesme.crypto` sınıflarının sunucu ve istemcide v2 protokolüne nasıl bağlandığını anlatır. Çerçeve kodları, yöntem kimlikleri, anahtar türetme, `KEY_READY` ve güvenli kayıt biçimi ekipçe onaylanmıştır.

## Uygulama durumu

Belgede anlatılan parçaların koddaki yeri:

| Parça | Durum |
| --- | --- |
| Dört yöntemle üç oturum anahtarını kurma | Kodda var, birim testleri bellek içi kanalla çalışır. |
| HKDF `info` değeri | Kodda v2.2 biçimi var, RSA ve ECDH vektörleriyle test edilir. |
| Kayıt HMAC'i ve onay anahtarları | `SessionKeys` içinde var. `SessionCrypto` ikisini de kullanır. |
| 11–14 çerçeve kodları | `MessageType` içinde var. |
| Soket üzerinden el sıkışma, `KEY_READY` | Kodda var. Sunucuda `ServerHandshake`, istemcide `SecureHandshake`. Dört yöntem yerel soket üzerinden test edilir. |
| Manuel AES-128, CBC ve PKCS#7 | Kodda var (`AesCbc`), JDK çıktısıyla karşılaştırılır. |
| Güvenli kayıt (sıra, yön ve HMAC ile koruma) | `SessionCrypto` içinde var. Sunucu ve istemci metin, PDF ve teslim onayında kullanır. |
| Ölçüm aracı | `HandshakeBenchmark` içinde var. |

## Kapsam

- Güvenli modda her istemci bağlantısı için ayrı bir **AES-128** anahtarı kurulur. Uygulama verisini manuel AES şifreler.
- RSA-2048, DH-2048, ECDH (P-256) ve ML-KEM-768 yalnızca oturum anahtarlarını kurmak için kullanılır.
- Güvenli metin ve PDF kayıtlarının bütünlüğü **HMAC-SHA-256** ile korunur.
- Her oturumda üç ayrı anahtar bulunur: AES anahtarı (16 bayt), kayıt HMAC anahtarı (32 bayt) ve onay anahtarı (32 bayt).

## Sınıflar

| Sınıf | Görevi |
| --- | --- |
| `RsaKeyExchange`, `DhKeyExchange`, `EcdhKeyExchange`, `MlKemKeyExchange` | Yönteme özel anahtar üretimi, açık anahtar okuma ve doğrulama, anahtar türetme. |
| `KeyUtils` | AES anahtarı üretimi ve HKDF-SHA-256 ile AES, kayıt HMAC'i ve onay anahtarlarını türetme. |
| `KeyExchange` | Dört yöntemin el sıkışma sırasını yürüten arayüz. Soketi ve `MessageType`'ı bilmez, mesajları `KeyExchange.Channel` üzerinden yollar. |
| `SessionKeys` | Bir bağlantının sonuç anahtarları. Yöntemi, AES anahtarını, kayıt HMAC anahtarını ve onay anahtarını tutar. |
| `SessionCrypto` | `KEY_READY` etiketini hesaplar, güvenli kayıtları korur ve açar. İki yönün sayaçlarını tutar. |
| `FrameChannel`, `Transcript` | `KeyExchange.Channel` adımlarını v2 çerçevelerine çevirme ve `T` özetini hesaplama. |
| `ServerHandshake`, `SecureHandshake` | El sıkışmanın sunucu ve istemci tarafı. |
| `KeyExchangeMetrics` | Ölçüm örnekleri ve 10 ölçümün ortalaması. `Method` sıralaması ve `id()` ile verilen yöntem baytları da buradadır. |

### `KeyExchange`

```java
KeyExchange exchange = KeyExchange.forMethod(KeyExchangeMetrics.Method.ECDH);
SessionKeys keys = exchange.establishServer(channel); // sunucuda
SessionKeys keys = exchange.establishClient(channel); // istemcide
```

- `forMethod(Method)` dört yöntemden birini döndürür. Uygulamalar durum tutmaz, her çağrı yeni anahtar malzemesi üretir.
- `establishServer(Channel)` ve `establishClient(Channel)` el sıkışma bitene kadar bloklar. Hata durumunda `GeneralSecurityException` veya `IOException` atar.
- `Channel` mesajları `send(Step, byte[])` ve `receive(Step expected)` ile taşır. `Step.PUBLIC` açık anahtarı, `Step.DATA` şifreli AES anahtarını veya kapsülü belirtir. Beklenen adım gelmezse `receive` `ProtocolException` atar. `keyGenerated(long nanos)` o ucun anahtar üretim süresini ölçüm için bildirir.

### `SessionKeys`

- `aesKey()` manuel AES'e verilecek 16 baytın kopyasını döndürür.
- `aesSecretKey()` aynı anahtarı JDK `Cipher` karşılaştırması için `SecretKey` olarak verir.
- `recordHmacKey()` güvenli kayıt etiketi için 32 baytın kopyasını döndürür.
- `confirmKey()` `KEY_READY` etiketi için 32 baytın kopyasını döndürür.
- `method()` anahtarların hangi yöntemle kurulduğunu söyler.
- `destroy()` bağlantı kapanınca üç anahtarın baytlarını sıfırlar. Sonraki erişim `IllegalStateException` atar. `toString()` anahtarları yazmaz.

## Çerçeveler

Çerçeveler v2 biçimini kullanır: `4 bayt uzunluk | 1 bayt sürüm (2) | 1 bayt tür | içerik`.

| Kod | Tür | Yön | İçerik |
| ---: | --- | --- | --- |
| 11 | `KEY_START` | İstemci → sunucu | Yöntem kimliği, 1 bayt |
| 12 | `KEY_PUBLIC` | İki yönde | X.509 kodlu açık anahtar (`getPublic().getEncoded()`) |
| 13 | `KEY_DATA` | İstemci → sunucu | RSA-OAEP ile şifreli AES anahtarı veya ML-KEM kapsülü |
| 14 | `KEY_READY` | İki yönde, önce istemci | Anahtar onay etiketi, 16 bayt |

| Kimlik | Yöntem | `KeyExchangeMetrics.Method` |
| ---: | --- | --- |
| `0x01` | RSA-2048 | `RSA_2048` |
| `0x02` | DH-2048 (RFC 3526 Grup 14) | `DH_2048` |
| `0x03` | ECDH P-256 (`secp256r1`) | `ECDH` |
| `0x04` | ML-KEM-768 | `ML_KEM_768` |

`KEY_START` örnekleri: RSA için `00 00 00 03 02 0B 01`, ECDH için `00 00 00 03 02 0B 03`.

### Bağlantı akışı

1. Bağlantı mevcut `HELLO` / `WELCOME` akışıyla başlar. Şifresiz modda mevcut akış sürer.
2. Güvenli modda istemci `KEY_START` ile yöntem kimliğini gönderir.
3. Sunucu `KEY_PUBLIC` gönderir. İstemci RSA ve ML-KEM'de `KEY_DATA`, DH ve ECDH'de kendi `KEY_PUBLIC` çerçevesiyle yanıt verir.
4. İstemci son anahtar mesajının ardından ilk `KEY_READY` çerçevesini gönderir.
5. Sunucu istemcinin etiketini doğrular ve kendi `KEY_READY` çerçevesini gönderir. Bu çerçeve yazılınca o bağlantı için yönlendirmeyi açar.
6. İstemci sunucunun etiketini doğrulayınca oturum hazırdır ve normal okuyucu başlar.

```text
İstemci                                   Sunucu
  | HELLO  --------------------------------> |
  | <------------------------------- WELCOME |
  | KEY_START (yöntem) --------------------> |
  | <---------------------------- KEY_PUBLIC |
  | KEY_DATA veya KEY_PUBLIC --------------> |
  | KEY_READY (rol 0x01) ------------------> |  doğrular
  | <----------------- KEY_READY (rol 0x02)  |  yönlendirme açılır
  | doğrular, okuyucu başlar                 |
```

- Yönlendirme açılmadan önce o bağlantıdan `TEXT` ve `FILE_*` kabul edilmez, o bağlantıya başka istemcinin verisi iletilmez.
- Her uçta oturumun hazır olması için **toplam 10 saniye** vardır. Sunucuda süre bağlantı kabul edilince, istemcide TCP bağlantısı açılmadan hemen önce başlar. Her okumada yeniden başlamaz.
- Yanlış yöntem, yanlış sıra, geçersiz veri, onay hatası veya zaman aşımında bağlantı kapanır. Yöntem değiştirmek için yeni bağlantı açılır.

| Yöntem | 1. sunucu → istemci | 2. istemci → sunucu | Anahtar |
| --- | --- | --- | --- |
| RSA-2048 | `KEY_PUBLIC` RSA açık anahtarı, 294 bayt | `KEY_DATA` OAEP ile şifreli AES anahtarı, 256 bayt | İstemci `KeyUtils.generateAesKey()` ile üretir, sunucu `decryptAesKey` ile açar. |
| DH-2048 | `KEY_PUBLIC` DH açık anahtarı, gözlenen 554–557 bayt | `KEY_PUBLIC` DH açık anahtarı, gözlenen 554–557 bayt | İki uç `deriveSessionKeys` ile HKDF-SHA-256 üzerinden türetir. |
| ECDH | `KEY_PUBLIC` EC açık anahtarı, 91 bayt | `KEY_PUBLIC` EC açık anahtarı, 91 bayt | İki uç `deriveSessionKeys` ile HKDF-SHA-256 üzerinden türetir. |
| ML-KEM-768 | `KEY_PUBLIC` ML-KEM açık anahtarı, 1206 bayt | `KEY_DATA` kapsül, 1088 bayt | İstemci `encapsulate`, sunucu `decapsulate` sonrası HKDF-SHA-256. |

Boyutlar JDK 25 üzerinde X.509 (DER `SubjectPublicKeyInfo`) kodlamasıyla ölçüldü ve çerçeve başlığını içermez. RSA-OAEP hem özet hem MGF1 için SHA-256 kullanır, OAEP etiketi boştur.

DH açık anahtarının boyutu sabit değildir. JDK 25.0.1 ile 2.048 üretimde 554, 556 ve 557 bayt gözlendi. 554–557 aralığı bu örneklemin sonucudur, protokol sınırı değildir. Alıcı anahtarı boyutuna göre elemez, DER biçimini ve DH parametrelerini doğrular. DH açık anahtarı p ve g parametrelerini de taşıdığı için ham 256 baytlık değerden büyüktür. Bu fark rapordaki bayt karşılaştırmasında belirtilir.

## Anahtar türetme

| Yöntem | HKDF girdisi (IKM) | AES anahtarı |
| --- | --- | --- |
| RSA-2048 | OAEP ile taşınan rastgele 16 bayt | Bu 16 baytın kendisi, türetme yok |
| DH-2048 | Ortak değer, 256 bayt | HKDF, `aes-128` |
| ECDH P-256 | Ortak noktanın x koordinatı, 32 bayt | HKDF, `aes-128` |
| ML-KEM-768 | Ortak sır, 32 bayt | HKDF, `aes-128` |

DH ve ECDH girdileri işaretsiz big-endian yazılır ve gerekirse soldan sıfırla tam uzunluğa tamamlanır.

```text
HKDF  = HKDF-SHA-256 (RFC 5869, extract ve expand)
salt  = 32 sıfır bayt
info  = ASCII("guvenli-haberlesme/v2.2/" + amaç) || 0x00 || yöntem baytı
```

| Amaç | Uzunluk | Kullanım | Yöntemler |
| --- | ---: | --- | --- |
| `aes-128` | 16 bayt | Kayıt şifreleme | DH, ECDH, ML-KEM |
| `record-hmac` | 32 bayt | Kayıt bütünlüğü | Dört yöntem |
| `key-confirm` | 32 bayt | `KEY_READY` etiketi | Dört yöntem |

RSA'da kayıt HMAC'i ve onay anahtarı, taşınan AES anahtarından türetilir. Bu yüzden AES anahtarı açığa çıkarsa diğer iki anahtar da etkilenir. Bu tercih raporun 4. bölümünde açıklanır.

## `KEY_READY` etiketi

```text
etiket = HMAC-SHA-256(onay anahtarı, rol baytı || T) çıktısının ilk 16 baytı
T      = SHA-256(HELLO || WELCOME || KEY_START || KEY_PUBLIC || son istemci anahtar mesajı)
```

- Rol baytı istemci için `0x01`, sunucu için `0x02`. Böylece bir ucun etiketi diğerinin etiketi yerine kullanılamaz.
- `T` hesabına çerçeveler ağdaki sırayla ve 6 baytlık v2 başlıkları dâhil tam olarak girer. Son istemci mesajı RSA ve ML-KEM'de `KEY_DATA`, DH ve ECDH'de `KEY_PUBLIC` çerçevesidir. `KEY_READY` çerçeveleri `T`'ye girmez, iki etiket aynı `T` ile hesaplanır.
- Etiketler `MessageDigest.isEqual` ile karşılaştırılır. Eşleşmezse bağlantı kapanır.
- Etiket iki ucun aynı anahtara sahip olduğunu ve aynı el sıkışma mesajlarını gördüğünü gösterir. Açık anahtarın gerçekten sunucuya ait olduğunu kanıtlamaz.

## Güvenli kayıt biçimi

Son `KEY_READY` sonrasında `CAPABILITIES`, metin, PDF, teslim onayı, hata ve `QUIT` çerçeveleri bu biçimle taşınır. V2 başlığı ve tür baytı aynı kalır, yalnızca yük korunur.

```text
yük    = sıra (8 bayt, big-endian) || IV (16) || şifreli yük || HMAC etiketi (32)
etiket = HMAC-SHA-256(kayıt HMAC anahtarı, v2 başlığı (6) || yön baytı || sıra || IV || şifreli yük)
```

- Şifreleme manuel AES-128, CBC modu ve PKCS#7 dolgudur. Her kayıt için `SecureRandom` ile yeni 16 baytlık IV üretilir.
- Yön baytı istemci → sunucu için `0x01`, sunucu → istemci için `0x02`. Yön baytı ağda taşınmaz, yalnızca HMAC hesabına girer.
- HMAC'e giren başlık ağdaki başlıktır, uzunluk alanı korunmuş yükün uzunluğunu içerir.
- İki yönün sayaçları ayrıdır ve sıfırdan başlar.
- Alıcı etiketi ve sırayı **şifre çözmeden önce** doğrular. Yanlış etiket veya sıra taşıyan kayıt işlenmez.
- V2 başlığı açık taşındığı için Wireshark'ta çerçevenin türü görülür, içeriği görülmez.

## Sunucu ve istemcide kullanım

`FrameChannel`, `Step.PUBLIC` adımını `KEY_PUBLIC`, `Step.DATA` adımını `KEY_DATA` çerçevesine eşler. `KEY_PUBLIC` yükü 1–4096 bayt, `KEY_DATA` yükü 256 veya 1088 bayt olmalıdır. Gönderilen ve alınan anahtar çerçevelerini `Transcript` nesnesine ekler. `Transcript` çerçeveleri 6 baytlık başlıklarıyla SHA-256'ya katar ve `T` değerini üretir.

### Sunucu, `ServerHandshake`

`ClientHandler`, güvenli modda `WELCOME` çerçevesini yazdıktan sonra `ServerHandshake.establish(hello, welcome)` çağırır.

1. `HELLO`, `WELCOME` ve gelen `KEY_START` özete eklenir. Yöntem baytı 1–4 dışındaysa el sıkışma reddedilir.
2. `KeyExchange.forMethod(method).establishServer(channel)` oturum anahtarlarını kurar.
3. İstemcinin `KEY_READY` etiketi doğrulanır, sunucunun etiketi gönderilir ve `SessionCrypto` döner.
4. `ClientHandler` istemciyi ancak bundan sonra yönlendirmeye açar.

| Hata kodu | Durum |
| --- | --- |
| `MODE_MISMATCH` | `WELCOME` sonrasında `KEY_START` gelmedi veya şifresiz sunucuya anahtar çerçevesi geldi. |
| `UNSUPPORTED_KEY_METHOD` | Yöntem baytı geçersiz. |
| `KEY_EXCHANGE_FAILED` | Anahtar mesajı okunamadı, geçersiz veya sırası yanlış. |
| `KEY_CONFIRM_FAILED` | İstemcinin `KEY_READY` etiketi yanlış veya gelmedi. |

- Bu hatalarda sunucu kodu açık bir `ERROR` çerçevesiyle göndermeyi dener ve bağlantıyı kapatır. Onay tamamlanmadıysa kurulan anahtarlar silinir.
- A'dan gelen veri A'nın `SessionCrypto` nesnesiyle çözülür, B'ye gitmeden önce B'nin nesnesiyle yeniden korunur.
- Bağlantı kapanırken `SessionCrypto.close()` anahtarları `SessionKeys.destroy()` ile siler.

### İstemci, `SecureHandshake`

`TcpClient`, `WELCOME` çerçevesini aldıktan sonra `SecureHandshake.establish(hello, welcome, method)` çağırır.

1. `KEY_START` gönderilir ve `KeyExchange.forMethod(method).establishClient(channel)` oturum anahtarlarını kurar.
2. İstemci kendi `KEY_READY` etiketini gönderir, ardından sunucunun etiketini doğrular.
3. `SessionCrypto` döner. Sonraki bütün çerçeveler bu nesneyle korunur.

- **El sıkışma `startReader()` çağrısından önce biter.** Okuma iş parçacığı önce başlasaydı `KEY_PUBLIC` ve `KEY_READY` çerçevelerini o tüketir ve el sıkışma kilitlenirdi.
- 10 saniyelik toplam sınırı iki uçta da ayrı bir zamanlayıcı uygular. Süre dolunca soketi kapatır. `setSoTimeout` tek bir okumayı sınırladığı için toplam süreyi tek başına sağlamaz.
- Güvenli bağlantı kurulamazsa istemci kendiliğinden şifresiz bağlantıya geçmez.
- İki uçta da `setTcpNoDelay(true)` açıktır ve çıkış akışı 131.076 baytlık `BufferedOutputStream` ile tamponlanır. `FrameCodec.write` başlığı ve yükü ayrı yazar, sonunda `flush()` çağırır. Tampon olmadan bu yazmalar ayrı TCP segmentlerine bölünebilir ve Nagle ile gecikmeli ACK birleşince yapay gecikme oluşabilir. Bu durum hem süre ölçümünü hem Wireshark'taki paket sayısını bozar.

## Bozuk veri ve anahtar onayı

`src/test` altındaki testler, yolda tek bir bit değiştirildiğinde ne olduğunu gösterir.

| Bozulan mesaj | Sonuç |
| --- | --- |
| RSA `KEY_DATA` | Sunucu OAEP hatasıyla reddeder. |
| ECDH açık anahtarı | Nokta eğri üzerinde olmadığı için reddedilir. |
| RSA açık anahtarı | İstemcide hata oluşmayabilir. İstemci bozuk anahtarla şifreler, hata ancak sunucu açarken çıkar. |
| DH açık anahtarı | Değer yarı olasılıkla yine geçerli alt grupta kalır. Hata olmadan iki uç farklı anahtar türetir. |
| ML-KEM açık anahtarı veya kapsülü | Hata olmaz. ML-KEM "implicit rejection" uygular, sunucu farklı bir anahtar türetir. |

Bu yüzden el sıkışmanın başarılı sayılması için yalnızca istisna olmaması yetmez. **İki yöndeki `KEY_READY` etiketinin doğrulanması zorunludur.** Etiket yoksa uyuşmazlık ancak ilk güvenli kayıt reddedildiğinde fark edilir.

Bu belgedeki akış ortadaki adam saldırısını engellemez. Saldırgan iki uçla ayrı ayrı anahtar kurabilir. Açık anahtarın kime ait olduğunu doğrulama ayrı bir adımdır ve raporda sınırlama olarak belirtilir.

## Ölçümler

`HandshakeBenchmark` dört yöntemi çalışan bir güvenli sunucuya karşı ölçer. Her deneme ayrı bir bağlantıdır. Yöntem başına önce kaydedilmeyen 10 ısınma bağlantısı, sonra kaydedilen 10 deneme yapılır. Çalıştırma komutu depo kökündeki [README](../README.md#anahtar-değişimi-ölçümü) dosyasındadır.

Süreler nanosaniye cinsinden kaydedilir. El sıkışma süresi, istemcide `KEY_START` gönderiminden hemen önce başlar ve sunucunun `KEY_READY` etiketi doğrulanınca biter. İki ucun anahtar üretimi bu sürenin içindedir, bu yüzden üretim süresi ayrıca eklenmez.

| Uç | Üretim süresine giren işlem |
| --- | --- |
| Sunucu | Dört yöntemde de anahtar çifti üretimi |
| İstemci, RSA | AES anahtarı üretimi |
| İstemci, DH ve ECDH | Anahtar çifti üretimi |
| İstemci, ML-KEM | Kapsülleme ve ortak sırdan oturum anahtarlarının türetilmesi |

İstemcinin üretim süresi CSV dosyasına, sunucununki sunucu çıktısına `serverGenerationNanos` olarak yazılır. İki kayıt istemci portuyla eşleştirilir.

Uygulama baytları hesaplanırken iki yöndeki anahtar paylaşımı çerçeveleri, iki `KEY_READY` dâhil sayılır. v2'de her çerçeve, içerik boyutuna ek olarak 6 bayt başlık taşır. TCP/IP başlıkları bu sayıya dahil değildir. Ağ paket boyutu Wireshark ile ayrıca ölçülür. Her yöntem için 10 örnek `averageOfTen` metoduna verilir.

## HKDF-SHA-256 test vektörleri

Değerler sabit örnek girdilerle hesaplandı. Python `hmac` ile OpenSSL'in ve JDK 27'nin sonuçları aynı çıktı. RSA ve ECDH anahtarları `SessionKeysTest` içinde beklenen değer olarak kullanılır. `KEY_READY` etiketleri ve güvenli kayıt örneği testlerde sabit değer olarak henüz yer almaz. Girdiler yalnızca test içindir, tüm değerler onaltılıktır.

`T` iki örnekte de `202122232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f` alındı. Bu gerçek bir el sıkışmanın özeti değildir.

**RSA-2048**, yöntem baytı `01`

| Alan | Değer |
| --- | --- |
| Taşınan AES anahtarı (IKM) | `000102030405060708090a0b0c0d0e0f` |
| `record-hmac` | `ec78058582a82d4d27740e2d6ecbf1802b34e62ff6dab238449bb8654e719fd9` |
| `key-confirm` | `ceb0e69d718d5b13d9c1ad08e43754603f3f39bfeadd7ee60fba7a0edfc0bb77` |
| İstemci `KEY_READY` etiketi | `e05900992746b72b7b0f748043a6509b` |
| Sunucu `KEY_READY` etiketi | `f8709c4a1b427bb2cd019d6c79d2e0b0` |

**ECDH P-256**, yöntem baytı `03`

| Alan | Değer |
| --- | --- |
| Ortak x koordinatı (IKM) | `000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f` |
| `aes-128` | `2ad999aec31920b64f228d38a93e145f` |
| `record-hmac` | `bdd95acdaa10e968752c11c85266d80925705b2bb8606d796a90c2c734ad561e` |
| `key-confirm` | `413aceb744739de9c851c808f07a7bbaf9539e97157a5003bf625841b199eb04` |
| İstemci `KEY_READY` etiketi | `72be0099a254924c7799e0a9c09b8c55` |
| Sunucu `KEY_READY` etiketi | `cf0ffb65b403a9fa2e144e7abe2b91bd` |

**Güvenli kayıt**, yukarıdaki ECDH anahtarlarıyla. İstemci → sunucu, sıra 0, `bob` alıcısına `Merhaba` metni.

| Alan | Değer |
| --- | --- |
| Açık `TEXT` yükü | `03626f624d657268616261` |
| IV | `a0a1a2a3a4a5a6a7a8a9aaabacadaeaf` |
| Şifreli yük | `62292a0a316f86476ce24379f6401308` |
| V2 başlığı | `0000004a0203` |
| HMAC etiketi | `d8d3323961e2211f3e28a8bb61c7feadb1fa80a775b564f9b1f0277e50f436d5` |

Ağdaki tam çerçeve:

```text
0000004a02030000000000000000a0a1a2a3a4a5a6a7a8a9aaabacadaeaf62292a0a316f86476ce24379f6401308d8d3323961e2211f3e28a8bb61c7feadb1fa80a775b564f9b1f0277e50f436d5
```

## Testler

```text
cd guvenli-haberlesme
mvn test
```

`KeyExchangeTest` dört yöntemde iki ucun aynı üç anahtarı ürettiğini, her bağlantının yeni anahtar aldığını ve bozuk mesajın hiçbir zaman eşleşen anahtarla bitmediğini dener. `KeyHelpersTest` yanlış boyutlu, yanlış gruplu veya bozuk girdilerin reddedildiğini, `SessionKeysTest` anahtarların belgedeki vektörlerle eşleştiğini, kopyalanmasını ve silinmesini dener.

`SecureHandshakeTest` dört yöntemi yerel soket üzerinden sunucu koduyla dener, yanlış etiketin ve bozuk açık anahtarın reddedildiğini gösterir. `SecureConnectTest` istemcinin şifreli bağlantısını, süre sınırını ve değiştirilmiş kaydın reddini, `SecureTextTest` ve `SecurePdfTest` şifreli metin, PDF ve teslim onayını, `HandshakeBenchmarkTest` ölçüm aracını dener.

## Diğer parçalarla sözleşme

1. **Manuel AES:** `SessionKeys.aesKey()` 16 baytlık AES-128 anahtarını döndürür. Manuel AES bu baytları doğrudan kullanır, ek türetme yapmaz. CBC ve PKCS#7 `AesCbc` içindedir.
2. **Anahtarın kapsamı:** Üç anahtar da yalnızca o bağlantıya aittir. Sunucu A'nın kaydını A'nın anahtarlarıyla doğrulayıp çözer, B'ye B'nin anahtarlarıyla, B'nin sayacıyla ve yeni IV ile yeniden korur.
3. **Sunucu:** İki yönlü `KEY_READY` bitmeden yönlendirme açılmaz.
4. **İstemci:** El sıkışma `startReader()` çağrısından önce tamamlanır.

## Ekip teyidi bekleyenler

Aşağıdaki seçimler kodda uygulandı, ekip teyidi bekliyor.

- `KEY_PUBLIC` yükü için üst sınır 4096 bayt.
- Sunucu her çalıştırmada tek modda açılır. Argümansız veya `--mode=secure` ile güvenli, `--mode=plain` ile şifresizdir. Mod uyuşmazlığında bağlantı kapanır.
- El sıkışma hata kodları yukarıdaki tablodadır. Bozuk güvenli kayıtta sunucu `INVALID_SECURE_RECORD` gönderir ve bağlantı kapanır.
- Sunucu kimliği doğrulanmaz. Bilinen sunucu adresi ve kontrollü laboratuvar ağı varsayılır, kimlik doğrulama sonraki sürüme kalır.
- Ölçümde yöntem başına 10 ısınma ve 10 kayıtlı deneme, 131.076 baytlık çıkış tamponu kullanılır. TCP bağlantısı ve her okuma için ayrı ayrı 10 saniyelik zaman aşımı vardır.
