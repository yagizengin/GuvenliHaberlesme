// \Nealyen
package com.ktu.haberlesme.client;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;
import com.ktu.haberlesme.crypto.SessionCrypto;
import com.ktu.haberlesme.protocol.DeliveryPayload;
import com.ktu.haberlesme.protocol.DeliveryPayload.Kind;
import com.ktu.haberlesme.protocol.FileChunkPayload;
import com.ktu.haberlesme.protocol.FileEndPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.SecureTextPayload;
import com.ktu.haberlesme.protocol.TextPayload;
import com.ktu.haberlesme.transfer.PdfReceiver;


 
// Web yerine Swing yapısı kullanılacak sadece uygulayıcı sınıf değişti
// NOT : bütün ağ işini yapar (bağlan , kayıt , sms gonderme , quit ) 
//Ekrana hiçbir şey yazdirmaz. Gelen mesajları ClientListener ile gosterir
 
public class TcpClient implements Closeable {
    
    // CAPABILITIES içindeki PDF biti , PROTOCOL.md nin 2.1 kısmında anlatıldığı gibi 1 ise PDF desteği vardır
    private static final byte CAP_PDF = 0x01;

    // Bu hatalardan biri gelirse süren PDF gönderimi durur (PROTOCOL.md 2.1)
    private static final Set<String> PDF_ERRORS = Set.of(
            "RECIPIENT_NOT_AVAILABLE", "RECIPIENT_FILE_NOT_SUPPORTED",
            "INVALID_FILE_TRANSFER", "FILE_TRANSFER_FAILED", "FORWARD_FAILED");


    // Gelen PDF ler kullanıcı klasöründeki " gelen-pdf " isimli klasöre kaydedilir
    private static final Path DEFAULT_PDF_FOLDER = Path.of(System.getProperty("user.home"), "gelen-pdf");

    // Şifreli bağlantı en fazla 10 saniyede kurulmalı (PROTOCOL.md 2.2 için geçerli)
    private static final int SECURE_TIMEOUT_MILLIS = 10_000;

    // En büyük çerçeve bu kadar bayttır , tampona sığınca başlığı ayrı pakette gitmez (sunucuda da aynı calışır)
    private static final int OUTPUT_BUFFER_BYTES = 131_076;

    private final ClientListener listener;
    private volatile PdfSaver pdfSaver;          // gelen PDF lerin kaydedileceği yer , sonradan değişebilir

    private Socket socket;                      // sunucu ile baglantiyi socket yapar
    private DataInputStream in;
    private DataOutputStream out;
    private SessionCrypto session;               // şifreleme ve çözme , şifresiz bağlantıda null
    private String clientId;
    private volatile boolean closing;
    private volatile boolean pdfSupported;       // sunucu PDF i kabul etti mi kontrolu , cevap gelene kadar false
    private volatile String pdfError;            // gönderim sırasında gelen PDF hatası , yoksa null
    private final Object pdfLock = new Object(); // aynı anda tek PDF gönderilsin diye


    // Şifreli yollanan ve "iletildi" onayı beklenen metinler , UUID ile bulunur
    private final Map<UUID, TextPayload> waitingTexts = new ConcurrentHashMap<>();

    // Aynısı PDF ler için , -file- kullanıcının seçtiği dosyadır
    private record SentPdf(String to, Path file) {}
    private final Map<UUID, SentPdf> waitingPdfs = new ConcurrentHashMap<>();
    private volatile UUID sendingPdf;            // şu an yollanan PDF in kimliği , yoksa null

    // Alınmakta olan PDF , yoksa üçü de null. Sadece okuma thread i kullanır
    private FileStartPayload incomingPdf;
    private PdfReceiver pdfReceiver;
    private PdfSaver incomingSaver;

    public TcpClient(ClientListener listener) {
        this(listener, DEFAULT_PDF_FOLDER);
    }

    // Gelen PDF ler için başka klasör seçilebilir
    public TcpClient(ClientListener listener, Path pdfFolder) {
        this.listener = Objects.requireNonNull(listener, "listener");
        this.pdfSaver = new PdfSaver(pdfFolder);
    }

    // Sunucuya bağlanır ve kayıt olursak , Başarılı okunur arka planda okuma baslanir
    // Sunucu kaydı reddederse ProtocolException hatasi atar örnek , ID_ALREADY_USED 
    public void connect(String host, int port, String id) throws IOException {
        connect(host, port, id, null);
    }

    // Seçilen anahtar yöntemiyle şifreli bağlanır , method null ise bağlantı şifresizdir
    // Şifreli bağlantı kurulamazsa hata atar , kendiliğinden şifresiz bağlantıya geçemez
    public void connect(String host, int port, String id, Method method) throws IOException {
        connect(host, port, id, method, SECURE_TIMEOUT_MILLIS);
    }

    // synchronized = aynı anda iki kez connect çağrılmasın diye var 
    synchronized void connect(String host, int port, String id, Method method, int timeoutMillis) throws IOException {
        if (isConnected()) throw new IllegalStateException("Zaten bağlı");
        closing = false;
        pdfSupported = false;                   // her bağlantıda yeniden sorulur gönderebilemk için
        session = null;
        socket = new Socket();

        // true = bağlantı kuruldu ya da süre doldu , hangisi önce olursa o sayılıyor
        AtomicBoolean finished = new AtomicBoolean();
        if (method != null) closeAfter(socket, timeoutMillis, finished);

        try {
            socket.connect(new InetSocketAddress(host, port));
            // Küçük çerçeveler beklemeden gitsin (Nagle kapalı) , ölçüm için gerekli kisim
            socket.setTcpNoDelay(true);
            // FrameCodec.write her çerçeveden sonra zaten flush yaptığı için mesajlar tamponda kalmaz
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), OUTPUT_BUFFER_BYTES));

            Frame hello = new Frame(MessageType.HELLO, id.getBytes(StandardCharsets.UTF_8));
            Frame welcome = register(hello);
            clientId = new String(welcome.payload(), StandardCharsets.UTF_8);

            // Okuma thread i başlamadan biter , bundan sonraki bütün çerçeveler şifreli
            if (method != null) session = new SecureHandshake(in, out).establish(hello, welcome, method);
            announcePdfSupport();
            if (!finished.compareAndSet(false, true)) throw new SocketTimeoutException();
        } catch (IOException | RuntimeException e) {
            boolean timedOut = !finished.compareAndSet(false, true);
            socket.close();
            if (session != null) session.close();
            if (timedOut) throw new SocketTimeoutException("Şifreli bağlantı süresinde kurulamadı");
            throw e;
        }

        startReader();
    }

    // Süre dolduğunda bağlantı hâlâ kurulmadıysa soketi kapatır , bekleyen okuma da hata verip biter
    private static void closeAfter(Socket socket, int millis, AtomicBoolean finished) {
        Thread.startVirtualThread(() -> {
            try {
                Thread.sleep(millis);
                if (finished.compareAndSet(false, true)) socket.close();
            } catch (InterruptedException | IOException ignored) {
                // Soket zaten kapanmıstır
            }
        });
    }

    // HELLO yollar , WELCOME gelirse onu döndürür , ERROR gelirse hata atar
    private Frame register(Frame hello) throws IOException {
        send(hello);

        // Sunucunun cevabını oku null = sunucu bağlantıyı kapatmıştır
        Frame reply = FrameCodec.read(in);
        if (reply == null) throw new IOException("Sunucu kayıt sırasında bağlantıyı kapattı");

        return switch (reply.type()) {
            case WELCOME -> reply;
            case ERROR -> throw new ProtocolException(new String(reply.payload(), StandardCharsets.UTF_8));
            default -> throw new ProtocolException("Beklenmeyen yanıt: " + reply.type());
        };
    }

    // Sunucuya "PDF destekliyorum" der , Cevap burada beklenmez , handle içinde işlenir
    private void announcePdfSupport() throws IOException {
        send(new Frame(MessageType.CAPABILITIES, new byte[] { CAP_PDF }));
    }

    
    // Alıcıya metin yollar gecersiz alıcı kimliğinde IllegalArgumentException fırlatır

    // Şifreli bağlantıda metnin başına UUID eklenir , sonucu onTextDelivered veya onTextFailed bildirir
    
    public synchronized void sendText(String recipient, String text) throws IOException {
        TextPayload message = new TextPayload(recipient, text);
        if (session == null) {
            send(new Frame(MessageType.TEXT, message.encode()));
            return;
        }

        UUID id = UUID.randomUUID();
        waitingTexts.put(id, message);          // onay çok hızlı gelebilir , önce listeye eklenir
        try {
            send(new Frame(MessageType.TEXT, new SecureTextPayload(id, message).encode()));
        } catch (IOException e) {
            waitingTexts.remove(id);
            throw e;
        }
    }

    // Alıcıya PDF yollar 
    //dosyanın tamamı sunucuya yazılınca döner

    // Dosya uygun değilse IOException, sunucu reddederse hata koduyla ProtocolException atar

    // Son parçadan sonra gelen hata ClientListener.onServerError ile bildirilir

    // Şifreli bağlantıda sonucu onPdfDelivered veya onPdfNotDelivered bildirir
    
    public void sendPdf(String recipient, Path file) throws IOException {
        synchronized (pdfLock) {
            if (!isConnected()) throw new IllegalStateException("Bağlı değil");
            if (!pdfSupported) throw new IOException("Sunucu PDF aktarımını kabul etmedi");
            UUID id = UUID.randomUUID();
            pdfError = null;
            sendingPdf = id;
            synchronized (this) {
                if (session != null) waitingPdfs.put(id, new SentPdf(recipient, file));
            }
            try {
                new PdfSender(this::send, () -> pdfError).send(id, recipient, file);
            } catch (IOException | RuntimeException e) {
                waitingPdfs.remove(id);         // tamamı gitmedi , onay da gelmez
                throw e;
            } finally {
                sendingPdf = null;
            }
        }
    }

    // Gelen PDF lerin klasörünü değiştirir , sonraki PDF den itibaren geçerli olur
    // Klasör yoksa ya da yazılamıyorsa IOException atar , eski klasör kalır
    public void setPdfFolder(Path folder) throws IOException {
        PdfSaver saver = new PdfSaver(folder);
        saver.checkWritable();
        pdfSaver = saver;
    }

    public Path getPdfFolder() {
        return pdfSaver.folder();
    }

    //QUIT yollar , bağlantıyı kapatır
    public void disconnect() throws IOException {
        if (!isConnected()) return;

        // Okuma thread'i bunun bilerek yapılan bir kapanış olduğunu bilsin.
        closing = true;
        try {
            send(new Frame(MessageType.QUIT, new byte[0]));
        } finally {
            socket.close();
        }
    }

    public String getClientId() {
        return clientId;
    }

    public boolean isConnected() {
        // Soket varsa ve açıksa baglanti vardir
        return socket != null && !socket.isClosed();
    }

    // Sunucu PDF i kabul ettiyse true. Cevap gelene kadar false 
    public boolean isPdfSupported() {
        return pdfSupported;
    }


    // mesajlari okuyan thread başlatır , gelen mesajları ClientListener ile bildirir
    private void startReader() {
        SessionCrypto crypto = session;
        Thread reader = new Thread(() -> readLoop(crypto), "server-reader-" + clientId);
        reader.setDaemon(true);
        reader.start();
    }

    //thread in isini yap (çerceve geldikte oku ve ClientListener ile bildir)
    private void readLoop(SessionCrypto crypto) {
        String reason = "Sunucu bağlantıyı kapattı";
        try {
            Frame frame;

            // NOT : FrameCodec.read null dönerse sunucu bağlantıyı kapatmıştır, döngü biter
            while ((frame = FrameCodec.read(in)) != null) {
                // Şifreliyse önce doğrulanıp açılır , bozuk kayıtta hata atar ve bağlantı kapanır
                if (crypto != null) frame = crypto.unprotect(frame);
                handle(frame, crypto);
            }
        } catch (IOException e) {
            //Bağlanti hatasını tutan alan
            reason = "Bağlantı hatası: " + e.getMessage();
        } finally {
            try { socket.close(); } catch (IOException ignored) {}      //dosya tam gelmediyse kalanı siler , hata döndürür
            closeSession(crypto);                                           //bağlantı bitince listeyi siler
            failPdf("Bağlantı kapandı, dosya yarım kaldı");
            listener.onDisconnected(closing ? null : reason);
        }
    }

    // Anahtarları siler , send ile aynı kilitte olduğu için süren bir gönderimin ortasında silinmez 
    private synchronized void closeSession(SessionCrypto crypto) {
        if (crypto != null) crypto.close();
        waitingTexts.clear();
        waitingPdfs.clear();
    }

    // crypto şifresiz bağlantıda null dır
    private void handle(Frame frame, SessionCrypto crypto) {
        switch (frame.type()) {
            case FROM -> {
                try {
                    if (crypto == null) {
                        TextPayload msg = TextPayload.decode(frame.payload());
                        listener.onMessage(msg.id(), msg.text());
                    } else {
                        SecureTextPayload msg = SecureTextPayload.decode(frame.payload());
                        listener.onMessage(msg.message().id(), msg.message().text());
                        confirm(new DeliveryPayload(Kind.TEXT, msg.messageId()), crypto);
                    }
                } catch (ProtocolException e) {
                    // İçerik çözülemediyse hata olarak bildir
                    listener.onServerError("BAD_FROM_FRAME");
                }
            }
            case CAPABILITIES -> {
                // Cevap 1 bayttır , PDF biti 1 ise PDF gönderilebilir durumdadır
                byte[] caps = frame.payload();
                pdfSupported = caps.length == 1 && (caps[0] & CAP_PDF) != 0;
            }
            case ERROR -> {
                String error = new String(frame.payload(), StandardCharsets.UTF_8);
                if (crypto == null) handleError(error);
                else handleSecureError(error);
            }                                           // Gelen hata ve onay ilgili metota gider
            case DELIVERED -> {
                if (crypto == null) listener.onServerError("UNEXPECTED_FRAME_" + frame.type());
                else handleDelivered(frame);
            }
            case FILE_START -> startPdf(frame);
            case FILE_CHUNK -> appendPdf(frame);        
            case FILE_END -> finishPdf(frame, crypto);
            default -> listener.onServerError("UNEXPECTED_FRAME_" + frame.type());
        }
    }

    private void handleError(String code) {
        if (PDF_ERRORS.contains(code)) pdfError = code;     // süren PDF gönderimi durur
        listener.onServerError(code);
    }

    
    private void handleSecureError(String error) {              // handlePdfError ve handleSecureError hatayı dogru mesaja ay da pdf e bağlar 
        String[] parts = error.split("\\|");
        UUID id = null;
        if (parts.length == 3) {
            try {
                id = UUID.fromString(parts[2]);
            } catch (IllegalArgumentException e) {
                // UUID okunamadı , hata olduğu gibi döndürülür
            }
        }
        if (id != null && parts[1].equals("PDF")) {
            handlePdfError(id, parts[0]);                      // handlePdfError ve handleSecureError hatayı dogru mesaja ay da pdf e bağlar   
            return;
        }

        TextPayload message = id != null && parts[1].equals("TEXT") ? waitingTexts.remove(id) : null;
        if (message == null) handleError(error);
        else listener.onTextFailed(message.id(), message.text(), parts[0]);
    }

    // Hata sadece kendi PDF ini durdurur , o sırada başka PDF yollanıyorsa o devam eder
    private void handlePdfError(UUID id, String code) {
        if (id.equals(sendingPdf)) pdfError = code;
        SentPdf pdf = waitingPdfs.remove(id);
        if (pdf == null) listener.onServerError(code);
        else listener.onPdfNotDelivered(pdf.to(), pdf.file(), code);
    }

    // Alıcı metni veya PDF i aldı onay istiyor , listede olmayan onay yok sayılır  
    private void handleDelivered(Frame frame) {
        try {
            DeliveryPayload delivery = DeliveryPayload.decode(frame.payload());
            if (delivery.kind() == Kind.PDF) {
                SentPdf pdf = waitingPdfs.remove(delivery.id());
                if (pdf != null) listener.onPdfDelivered(pdf.to(), pdf.file());
                return;
            }
            TextPayload message = waitingTexts.remove(delivery.id());
            if (message != null) listener.onTextDelivered(message.id(), message.text());
        } catch (ProtocolException e) {
            listener.onServerError("BAD_DELIVERED_FRAME");
        }
    }

    // Sunucuya "aldım" der. Ayrı thread de , çünkü okuma thread i yazmayı beklerse
    // iki taraf aynı anda büyük dosya yollarken birbirini kilitleyebilir
    private void confirm(DeliveryPayload delivery, SessionCrypto crypto) {
        Thread.startVirtualThread(() -> {
            try {
                sendDelivered(delivery, crypto);
            } catch (IOException ignored) {
                // Bağlantı kopmuştur , okuma thread i bunu zaten bildirir
            }
        });
    }

    // Bu arada yeniden bağlanıldıysa eski mesajın onayı yollanmaz
    private synchronized void sendDelivered(DeliveryPayload delivery, SessionCrypto crypto) throws IOException {
        if (session == crypto) send(new Frame(MessageType.DELIVERED, delivery.encode()));
    }

    // PDF in bilgileri geldiğinde , parçalar için geçici dosya kullanılır
    private void startPdf(Frame frame) {
        // Sunucu öncekini bitirmeden yenisine geçtiyse önceki yarım kalmıştır
        failPdf("Dosya yarım kaldı");
        try {
            incomingPdf = FileStartPayload.decode(frame.payload());
            incomingSaver = pdfSaver;       // klasör şimdi değişirse bu PDF yine eski yere kaydedilir
        } catch (ProtocolException e) {
            // Gönderen ve dosya adı okunamadı , sadece hata döndürülür
            listener.onServerError("BAD_FILE_START_FRAME");
            return;
        }
        try {
            pdfReceiver = new PdfReceiver(incomingPdf);

            // Program alma sırasında kapanırsa geçici dosya yine silinir
            pdfReceiver.temporaryFile().toFile().deleteOnExit();
        } catch (IOException e) {
            failPdf(pdfErrorText(e));
        }
    }

    // Parçayı geçici dosyaya ekler , sırayı ve boyutu PdfReceiver(yagiz) kontrol eder
    private void appendPdf(Frame frame) {
        if (pdfReceiver == null) return;        // reddedilen PDF in kalan parçaları atlanır
        try {
            pdfReceiver.append(FileChunkPayload.decode(frame.payload()));
        } catch (IOException e) {
            failPdf(pdfErrorText(e));
        }
    }

    // Boyut ve SHA-256 doğruysa PDF i kaydeder
    
    private void finishPdf(Frame frame, SessionCrypto crypto) {  // finishPdf Şifreli bağlantıda pdf i  "aldım" der , kaydedilemeyen PDF e onay verilmez    
        if (pdfReceiver == null) return;
        try {
            Path checked = pdfReceiver.finish(FileEndPayload.decode(frame.payload()));
            Path saved = incomingSaver.save(checked, incomingPdf.fileName());
            String from = incomingPdf.peerId();
            UUID id = incomingPdf.transferId();
            clearPdf();
            listener.onPdfReceived(from, saved);
            if (crypto != null) confirm(new DeliveryPayload(Kind.PDF, id), crypto);
        } catch (IOException e) {
            failPdf(pdfErrorText(e));
        }
    }

    // Alınan PDF varsa bırakır ve bildirir , metin sohbete devam eder
    private void failPdf(String reason) {
        if (incomingPdf == null) return;
        String from = incomingPdf.peerId();
        String name = PdfSaver.safeName(incomingPdf.fileName());
        clearPdf();
        listener.onPdfFailed(from, name, reason);
    }

    // Geçici dosyayı siler
    private void clearPdf() {
        try {
            if (pdfReceiver != null) pdfReceiver.close();
        } catch (IOException ignored) {
            // Şimdi silinemezse program kapanırken yeniden denenir (:deleteOnExit:)
        }
        pdfReceiver = null;
        incomingPdf = null;
        incomingSaver = null;
    }

    // ProtocolException = gelen veri yanlış
    private static String pdfErrorText(IOException e) {
        return e instanceof ProtocolException
                ? "Dosya bozuk veya eksik geldi (" + e.getMessage() + ")"
                : "Dosya kaydedilemedi (" + e.getMessage() + ")";
    }


    //  synchronized = iki gönderim aynı anda olursa baytları birbirine karışmasın diye 

    //  Bir çerçeveyi sunucuya yazdirir , bağlantı şifreliyse önce şifreler
    
    //  Şifreleme ve yazma aynı kilitte , yoksa sıra numaraları sunucuya karışık gider
    private synchronized void send(Frame frame) throws IOException {
        if (out == null) throw new IllegalStateException("Bağlı değil");
        if (session != null) {
            if (socket.isClosed()) throw new IOException("Bağlantı kapandı");     // anahtarlar silinmiş olabilir 
            frame = session.protect(frame);
        }
        FrameCodec.write(out, frame);
    }

    @Override
    public void close() throws IOException {
        disconnect();
    }
}
