# Haberleşme Protokolü

**TCP 1881 · Ağ sürümü 2.** Sunucu 2.1 PDF uzantısını destekler. Dosya aktarımı yalnız yetenek bildirimiyle etkinleşir. Temel v2 istemcileri metin göndermeyi sürdürebilir.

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

## Sürüm 2.1 · PDF aktarımı uzantısı

Bu bölüm şifresiz PDF akışını tanımlar. 2.1 belge revizyonudur. Ağda sürüm baytı **`2` (`0x02`)** ve yukarıdaki ikili çerçeve başlığı kullanılır. `HELLO`, `WELCOME`, `TEXT`, `FROM`, `ERROR` ve `QUIT` kendi v2 biçimleriyle çalışır.

### Yeni mesaj türleri

| Kod | Tür | Yön | İçerik sırası |
| ---: | --- | --- | --- |
| 7 | `FILE_START` | İstemci → sunucu veya sunucu → alıcı | Aktarım kimliği (16 bayt), kimlik uzunluğu (1 bayt), kullanıcı kimliği, dosya adı uzunluğu (2 bayt), dosya adı, toplam dosya boyutu (8 bayt), SHA-256 (32 bayt) |
| 8 | `FILE_CHUNK` | İstemci → sunucu veya sunucu → alıcı | Aktarım kimliği (16 bayt), parça sırası (4 bayt), parça verisi (1–65.536 bayt) |
| 9 | `FILE_END` | İstemci → sunucu veya sunucu → alıcı | Aktarım kimliği (16 bayt) |
| 10 | `CAPABILITIES` | İstemci → sunucu ve sunucu → istemci yanıtı | Özellik bayrakları (1 bayt). `0x01` PDF aktarımı desteğini belirtir. |

- Aktarım kimliği gönderenin oluşturduğu UUID'dir. Java'da önce `getMostSignificantBits()`, ardından `getLeastSignificantBits()` değeri 8'er bayt olarak yazılır. Sunucu alıcıya aktarırken aynı kimliği kullanır.
- `FILE_START` içindeki kullanıcı kimliği, istemciden sunucuya giderken **alıcıyı**, sunucudan istemciye giderken **göndereni** belirtir. Kimlik uzunluğu ve karakter kuralları `TEXT` ve `FROM` ile aynıdır. Sunucu gönderen kimliğini kayıtlı bağlantıdan alır.
- Dosya adı uzunluğu işaretsiz 2 bayttır ve UTF-8 baytlarını sayar. İzin verilen uzunluk 1–255 bayttır. Ad, kullanıcının gördüğü dosya adıdır. Sunucu dosyayı kendi belirlediği yerel adla saklar.
- Toplam dosya boyutu pozitif bir Java `long`, parça sırası sıfırdan başlayan bir Java `int` olarak taşınır. Çok baytlı sayılar big-endian yazılır. SHA-256 alanı dosyanın tamamına ait 32 ham bayttır.
- Bir parça en fazla **64 KiB** taşır. En büyük `FILE_CHUNK` için v2 uzunluk alanı `2 + 16 + 4 + 65.536 = 65.558` bayttır. Parçanın uzunluğu dış çerçeve uzunluğundan hesaplanır.

### Dosya desteğinin bildirilmesi

1. Her bağlantı mevcut `HELLO` ve `WELCOME` akışıyla başlar. İlk durumda sunucu bağlantının dosya desteğini kapalı kabul eder.
2. 2.1 desteklediği bilinen bir sunucuya bağlanan yeni istemci, `WELCOME` sonrasında `CAPABILITIES` ile `0x01` gönderir. Sunucu ilk geçerli bildirime, etkinleştirdiği bayrakları içeren bir `CAPABILITIES` ile yanıt verir. PDF akışı, yanıtta `0x01` biti etkin olduğunda başlar. Gelecekte başka bayraklar eklenirse bu revizyon yalnızca `0x01` bitini yorumlar.
3. Sunucu, yanıtı yazdıktan sonra dosya desteğini o bağlantı için kaydeder. `CAPABILITIES` yalnızca istemcinin geçerli bildirimi üzerine gönderilir. Sunucu `FILE_*` çerçevelerini yalnızca dosya desteği etkin bağlantılara yollar. Eski istemciye metin yönlendirmesi `TEXT` ve `FROM` ile sürer.
4. Sunucunun 2.1 desteği başlangıç ayarından bilinir. Sunucu desteği bilinmediğinde istemci temel v2 metin akışıyla bağlanır. Eski v2 sunucusu bilinmeyen türü okuduğunda bağlantıyı kapatır.

`CAPABILITIES` içinde yalnız PDF desteği varsa örnek çerçeve `00 00 00 03 02 0A 01` olur.

### Gönderme ve sunucudan yönlendirme

1. Gönderen, `FILE_START` ile alıcıyı ve dosyanın bilgilerini yollar. Sunucu alıcının çevrimiçi olduğunu ve dosya desteğini bildirdiğini kontrol eder. Alıcı eski v2 istemcisiyse yalnız gönderen `ERROR` içinde `RECIPIENT_FILE_NOT_SUPPORTED` alır. İki taraf da metin sohbetine devam eder.
2. Gönderen dosyayı sırasıyla `FILE_CHUNK` çerçeveleriyle gönderir ve `FILE_END` ile bitirir. Sunucu aynı aktarım kimliğini, artan parça sırasını ve toplam bayt sayısını kontrol ederek veriyi geçici dosyaya yazar. İlk sürümde her bağlantı yönünde aynı anda bir dosya aktarımı yürür. Alıcıya giden dosya akışları sırayla iletilir.
3. Sunucu `FILE_END` geldiğinde toplam boyutu ve SHA-256 özetini doğrular. Başlangıçta seçilen alıcı bağlantısının hâlâ açık ve dosya destekli olduğunu kontrol eder. Dosyayı geçici kopyadan okuyup kendi `FILE_START`, `FILE_CHUNK` ve `FILE_END` çerçeveleriyle alıcıya yollar. İlk çerçevede gönderenin kayıtlı kimliğini kullanır. İletim tamamlandığında sunucudaki geçici dosya silinir.
4. Alıcı da sıra, toplam boyut ve SHA-256 doğrulamasından sonra PDF'yi kaydeder. Doğrulama hatasında veya bağlantı kesintisinde yarım dosya temizlenir.

### Örnek dosya aktarımı

`resul` ve `yagiz` dosya desteğini etkinleştirmiş olsun. `resul`, `yagiz`'a `a.pdf` adıyla **dört ham sıfır bayt** (`00 00 00 00`) gönderir. Bu içerik, çerçeve baytlarını kısa tutmak için seçilmiştir. Örnekte aktarım kimliği `00000000-0000-0000-0000-000000000001` kullanılır.

**1. `FILE_START`** dosya bilgilerini taşır.

```text
00 00 00 47                                      # Uzunluk alanından sonraki 71 bayt
02                                               # Sürüm baytı
07                                               # Tür kodu (FILE_START)
00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 01  # Aktarım kimliği (16 bayt)
05                                               # Alıcı kimliğinin uzunluğu (5 bayt)
79 61 67 69 7A                                   # Alıcı kimliği (yagiz)
00 05                                            # Dosya adının uzunluğu (5 bayt)
61 2E 70 64 66                                   # Dosya adı (a.pdf)
00 00 00 00 00 00 00 04                          # Toplam dosya boyutu (4 bayt)
DF 3F 61 98 04 A9 2F DB 40 57 19 2D C4 3D D7 48  # SHA-256 özetinin ilk 16 baytı
EA 77 8A DC 52 BC 49 8C E8 05 24 C0 14 B8 11 19  # SHA-256 özetinin son 16 baytı
```

**2. `FILE_CHUNK`** tek parçayı taşır.

```text
00 00 00 1A                                      # Uzunluk alanından sonraki 26 bayt
02                                               # Sürüm baytı
08                                               # Tür kodu (FILE_CHUNK)
00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 01  # Aktarım kimliği (16 bayt)
00 00 00 00                                      # Parça sırası (0)
00 00 00 00                                      # Dosya içeriği (4 sıfır bayt)
```

**3. `FILE_END`** aktarım kimliğiyle dosyanın bittiğini bildirir.

```text
00 00 00 12                                      # Uzunluk alanından sonraki 18 bayt
02                                               # Sürüm baytı
09                                               # Tür kodu (FILE_END)
00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 01  # Aktarım kimliği (16 bayt)
```

Sunucu geçici dosyadaki dört baytı doğrular ve üç çerçeveyi `yagiz`'a yollar. Alıcıya yazılan `FILE_START` içindeki `05 79 61 67 69 7A` (`yagiz`) alanı `05 72 65 73 75 6C` (`resul`) olur. İki kimlik de beş bayt olduğu için uzunluk alanı `00 00 00 47` olur. Sunucu iletim sonunda geçici dosyayı siler.

### 2.1 hata kodları

Bu kodlar mevcut 5 numaralı `ERROR` çerçevesinin UTF-8 içeriğidir. Dosya hatası ilgili aktarımı reddeder veya sonlandırır. Çerçeve okunabildiği ve TCP bağlantısı açık olduğu sürece metin sohbeti sürer.

| Hata kodu | Durum |
| --- | --- |
| `INVALID_CAPABILITIES` | Özellik bildiriminin içeriği bir bayt değil veya bağlantının özellikleri daha önce belirlendi. |
| `RECIPIENT_NOT_AVAILABLE` | Hedef bağlantı yok, kapandı veya gönderen kendisini hedefledi. |
| `RECIPIENT_FILE_NOT_SUPPORTED` | Hedef çevrimiçi ve PDF desteği bu bağlantıda etkin değil. |
| `INVALID_FILE_TRANSFER` | PDF desteği etkinleşmeden dosya çerçevesi alındı veya aktarımın alanları, kimliği, parça sırası, boyutu ya da özeti geçersiz. |
| `FILE_TRANSFER_FAILED` | Sunucu PDF'yi okuyamadı veya kaydedemedi. |
| `FORWARD_FAILED` | Dosya çerçevesi alıcının soketine yazılamadı. |

`FILE_START` reddedildiğinde sunucu o aktarım kimliği için yolda olan `FILE_CHUNK` ve `FILE_END` çerçevelerini tüketip atar. Gönderen dosya hatasını alınca aynı aktarım kimliğiyle göndermeyi durdurur. Reddedilen kimlik bilgisi `FILE_END` veya bir sonraki `FILE_START` ile temizlenir. Başlamış bir aktarım hata veya kesintiyle sonlanırsa yarım dosya temizlenir.

**Sunucuda yükleme zaman aşımı.** Mevcut sunucu, kabul edilen `FILE_START` veya son yazılan parçadan itibaren varsayılan olarak 120 saniye bekler. Bu sürede yeni parça ya da `FILE_END` gelmezse geçici dosyayı siler ve gönderene `INVALID_FILE_TRANSFER` gönderir. Sohbet açık kalır. Bu süre yerel sunucu ayarıdır.

### Birlikte doğrulama

| Bağlantılar | Beklenen sonuç |
| --- | --- |
| 2.1 istemcisi ve eski v2 istemcisi | İki yönlü metin çalışır. Eski istemciye PDF isteğinde gönderen `RECIPIENT_FILE_NOT_SUPPORTED` alır. Aynı soketlerde sonraki metin ulaşır. |
| Dosya desteğini bildiren iki istemci | 64 KiB'den büyük PDF aktarılır. Özgün dosyanın, sunucudaki geçici dosyanın ve alıcıdaki kopyanın SHA-256 özetleri eşleşir. |
| Yanlış sıra veya özet | Parçalar alıcıya aktarılmaz. Yarım dosya temizlenir ve metin sohbeti sürer. |
| Aktarım sırasında soket kapanması | Yarım dosya ve bağlantıya ait aktarım durumu temizlenir. |
