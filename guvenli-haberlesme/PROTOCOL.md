# Haberleşme Protokolü

**Etkin sürüm 2.0.** Sunucu ve istemci, TCP portu 1881 üzerinden `FrameCodec` ile ikili çerçeve okur ve yazar.

## Sürüm 1.0 · Satır tabanlı protokol tarihçesi

**Tarih:** 03.11.2026

Bu sürüm, sunucu üzerinden şifresiz metin gönderimini tanımlar. Sürüm numarası yalnızca belgededir; mesajlarda gönderilmez.

### Temel kurallar

- Bağlantı: **TCP**, port: **1881**, karakter kodlaması: **UTF-8**.
- Her mesaj tek satırdır. Sonuna satır sonu eklenir ve `flush()` çağrılır.
- Alanlar `|` ile ayrılır. Mesaj metni `|` içerebilir, ancak satır sonu içeremez.
- Kullanıcı adı 1-32 karakterdir; yalnızca İngilizce harf, rakam, `_` ve `-` içerebilir. Aynı anda iki istemci aynı adı kullanamaz.
- Komutlar ve kullanıcı adları büyük/küçük harfe duyarlıdır.

### 1. Kayıt

İstemci ilk olarak kullanıcı adını gönderir:

```text
HELLO|yagiz
```

Sunucu kabul ederse şu yanıtı verir:

```text
WELCOME|yagiz
```

İstemci, mesaj göndermeden önce bu yanıtı bekler.

### 2. Mesaj gönderme

yagiz, kayıtlı olan engin'e mesaj gönderir:

```text
TEXT|engin|Merhaba
```

Sunucu mesajı ekrana yazar ve engin'e iletir:

```text
FROM|yagiz|Merhaba
```

Gönderici adı, sunucudaki kayıttan alınır. Gönderici bu isteğe yanıt olarak yalnızca bir hata tespit edilirse `ERROR` alır.

### 3. Bağlantıyı kapatma

İstemci şu komutu gönderir:

```text
QUIT
```

Sunucu bağlantıyı kapatır ve kullanıcı kaydını siler. Yanıt göndermez.

### Hatalar

Hata mesajının biçimi: `ERROR|HATA_KODU`

| Hata kodu | Anlamı |
| --- | --- |
| EXPECTED_HELLO | İlk mesaj HELLO olmalı. |
| INVALID_CLIENT_ID | Kullanıcı adı kurallara uygun değil. |
| ID_ALREADY_USED | Kullanıcı adı zaten kullanılıyor. |
| EXPECTED_TEXT | Mesajın biçimi TEXT, alıcı ve metin olmalı. |
| RECIPIENT_NOT_AVAILABLE | Alıcı bağlı değil veya kişi kendisine gönderiyor. |
| FORWARD_FAILED | Mesaj alıcıya iletilemedi. |

Yukarıdaki ilk üç hatada bağlantı kapatılır. Diğerlerinde bağlantı kullanılmaya devam edilebilir. Bağlantı koparsa hata yanıtı ulaşmayabilir.

Bu sürümde dosya gönderimi ve şifreleme yoktur.

## Sürüm 2.0 · İkili çerçeve

`ClientHandler`, istemciden gelen `HELLO`, `TEXT` ve `QUIT` çerçevelerini `FrameCodec` ile okur. `WELCOME`, `FROM` ve `ERROR` çerçevelerini aynı biçimde yazar.

```text
4 bayt uzunluk | 1 bayt sürüm | 1 bayt tür | içerik
```

- Uzunluk, kendi alanından sonraki bayt sayısıdır ve 2 ile 131.072 arasındadır. En anlamlı bayt önce yazılır (big-endian).
- Sürüm baytının değeri `2`'dir. Çerçeve sonunu uzunluk alanı belirler.
- `TEXT` ve `FROM` içinde kimlik uzunluğu tek bayttır. Ardından 1–32 ASCII kimlik baytı ve UTF-8 metin gelir. Kimlik kuralları 1.0 ile aynıdır.

| Kod | Tür | Yön | İçerik |
| --- | --- | --- | --- |
| 1 | `HELLO` | İstemci → sunucu | Kullanıcı adı, UTF-8 |
| 2 | `WELCOME` | Sunucu → istemci | Kabul edilen kullanıcı adı, UTF-8 |
| 3 | `TEXT` | İstemci → sunucu | Alıcı kimliğinin uzunluğu, alıcı kimliği, metin |
| 4 | `FROM` | Sunucu → alıcı | Gönderici kimliğinin uzunluğu, gönderici kimliği, metin |
| 5 | `ERROR` | Sunucu → istemci | Hata kodu, UTF-8 |
| 6 | `QUIT` | İstemci → sunucu | Boş |

`HELLO` ile `yagiz` gönderildiğinde örnek çerçeve şöyledir. Uzunluk `7` olur çünkü sürüm ve tür birer bayt, kullanıcı adı beş bayttır.

```text
00 00 00 07 | 02 | 01 | 79 61 67 69 7A
```

İstemci önce `HELLO` gönderir ve `WELCOME` yanıtını bekler. Başarılı bir `TEXT` isteğinde alıcıya `FROM` iletilir. Sunucu, gönderen kimliğini kayıtlı bağlantıdan alır. Boş içerikli `QUIT` geldiğinde sunucu bağlantıyı kapatır ve kullanıcı kaydını kaldırır.

### v2 hata kodları

`ERROR` çerçevesinin içeriği, tablodaki UTF-8 hata kodudur.

| Hata kodu | Durum | Bağlantı |
| --- | --- | --- |
| `EXPECTED_HELLO` | İlk çerçeve bilinen bir türde ve `HELLO` dışında. | Kapanır. |
| `INVALID_CLIENT_ID` | `HELLO` içindeki kimlik kurallara uymuyor. | Kapanır. |
| `ID_ALREADY_USED` | Kimlik hâlihazırda kayıtlı. | Kapanır. |
| `EXPECTED_TEXT` | Kayıttan sonra beklenmeyen tür, içerikli `QUIT` veya geçersiz `TEXT` alındı. | Açık kalır. |
| `RECIPIENT_NOT_AVAILABLE` | Alıcı bağlı değil veya gönderen kendisini hedefledi. | Açık kalır. |
| `FORWARD_FAILED` | `FROM` çerçevesi alıcıya yazılamadı. | Gönderenin bağlantısı açık kalır. |

`FrameCodec` bilinmeyen tür, desteklenmeyen sürüm, geçersiz uzunluk veya yarım çerçeve tespit ederse okuma durur ve bağlantı kapanır. Soket koptuğunda hata yanıtı ulaşmayabilir.
