# Anahtar paylaşımı

Bu belge `com.ktu.haberlesme.crypto` sınıflarının sunucu ve istemcide v2 protokolüne nasıl bağlanacağını anlatır. Aşağıdaki çerçeve adları öneridir. Tür kodları `MessageType` içinde iki taraf için ortak belirlenir.

## Bağlantı akışı

1. İstemci açılışında güvensiz mod veya dört anahtar paylaşım yönteminden biri seçilir. Bağlantıda önce mevcut `HELLO` / `WELCOME` akışı tamamlanır.
2. Güvenli modda seçilen yöntem istemciden sunucuya `KEY_START` çerçevesiyle bildirilir. Yöntem adları `RSA_2048`, `DH_2048`, `ECDH` ve `ML_KEM_768` olabilir. Güvensiz modda mevcut şifresiz akış kullanılır.
3. Seçilen yönteme göre açık anahtarlar `KEY_PUBLIC`, şifreli anahtar veya kapsül ise `KEY_DATA` çerçevesiyle taşınır.
4. Anahtar sunucuda hazır olduğunda istemciye `KEY_READY` gönderilir. Bu yanıt alınana kadar güvenli veri gönderilmez. Yöntem uyuşmazlığı veya geçersiz veri durumunda `ERROR` ile işlem sonlandırılır.

## Yöntemler

| Yöntem | Akış |
| --- | --- |
| RSA-2048 | Sunucuda `RsaKeyExchange.generateKeyPair()` ile anahtar çifti üretilir ve açık anahtar istemciye gönderilir. İstemcide `KeyUtils.generateAesKey()` ile AES anahtarı üretilir ve `encryptAesKey` ile sunucunun açık anahtarı kullanılarak şifrelenir. Şifreli 256 bayt sunucuya gönderilir ve `decryptAesKey` ile açılır. |
| DH-2048 | İki tarafta da `DhKeyExchange.generateKeyPair()` ile birer anahtar çifti üretilir. Önce sunucunun açık anahtarı istemciye, sonra istemcinin açık anahtarı sunucuya gönderilir. Her iki tarafta da kendi özel anahtarı ve gelen açık anahtar `deriveAesKey` metoduna verilir. |
| ECDH | DH ile aynı sıra izlenir. Anahtar üretme ve türetme işlemleri `EcdhKeyExchange` ile `secp256r1` eğrisi üzerinde yapılır. |
| ML-KEM-768 | Sunucuda `MlKemKeyExchange.generateKeyPair()` ile anahtar çifti üretilir ve açık anahtar istemciye gönderilir. İstemcide `encapsulate` çağrılır. Sonuçtaki `aesKey()` istemcide saklanır ve `ciphertext()` ile alınan 1088 baytlık kapsül sunucuya gönderilir. Sunucuda `decapsulate` ile aynı AES anahtarı elde edilir. |

Açık anahtarın baytları `getPublic().getEncoded()` ile alınır ve doğrudan `Frame` içeriğine konur. Alıcı tarafta bu baytlar, ilgili sınıfın `decodePublicKey(byte[])` metoduyla okunur. Özel anahtarlar ve açık hâlde AES anahtarı bağlantı üzerinden gönderilmez. Açık anahtarın kime ait olduğunu doğrulama, bağlantı protokolünün ayrı bir adımıdır. `KEY_READY` tek başına bunu doğrulamaz.

Her istemci bağlantısı için ayrı bir AES anahtarı saklanır. Manuel AES koduna `SecretKey.getEncoded()` ile alınan 16 bayt verilir. A'dan gelen veri sunucuda A'nın anahtarıyla çözülür ve B'ye gönderilmeden önce B'nin anahtarıyla şifrelenir.

## Ölçümler

`KeyExchangeMetrics.Sample` için süreler nanosaniye cinsinden kaydedilir. Anahtar üretimine hangi işlemlerin dahil edildiği belirtilir. Ağ üzerindeki değişim süresi, istemcide `KEY_START` gönderiminden `KEY_READY` alınmasına kadar ölçülebilir.

Uygulama baytları hesaplanırken iki yöndeki anahtar paylaşımı çerçeveleri sayılır. v2'de her çerçeve, içerik boyutuna ek olarak 6 bayt başlık taşır. TCP/IP başlıkları bu sayıya dahil değildir. Ağ paket boyutu Wireshark ile ayrıca ölçülür. Her yöntem için 10 örnek `averageOfTen` metoduna verilir.
