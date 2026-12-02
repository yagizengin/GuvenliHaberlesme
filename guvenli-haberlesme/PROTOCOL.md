# Haberleşme Protokolü

## Sürüm 1.0 · Satır tabanlı protokol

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

## Sürüm 2.0 · İkili çerçeve taslağı

`FrameCodec` bu çerçeve biçimini okuyup yazabiliyor. Sunucu bağlantıları şu anda 1.0 ile çalışıyor. 2.0 için sunucu ve istemci aynı ikili biçimi kullanmalı.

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

İlk denemede istemci `HELLO` gönderir, sunucu kaydı kabul ederse `WELCOME` döner.
