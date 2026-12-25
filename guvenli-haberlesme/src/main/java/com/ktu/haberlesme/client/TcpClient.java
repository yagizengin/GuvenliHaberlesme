// \Nealyen
package com.ktu.haberlesme.client;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ProtocolException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;

import com.ktu.haberlesme.protocol.FileChunkPayload;
import com.ktu.haberlesme.protocol.FileEndPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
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

    private final ClientListener listener;
    private volatile PdfSaver pdfSaver;          // gelen PDF lerin kaydedileceği yer , sonradan değişebilir

    private Socket socket;                      // sunucu ile baglantiyi socket yapar
    private DataInputStream in;
    private DataOutputStream out;
    private String clientId;
    private volatile boolean closing;
    private volatile boolean pdfSupported;       // sunucu PDF i kabul etti mi kontrolu , cevap gelene kadar false
    private volatile String pdfError;            // gönderim sırasında gelen PDF hatası , yoksa null
    private final Object pdfLock = new Object(); // aynı anda tek PDF gönderilsin diye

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
    // Sunucu kaydı reddederse ProtocolException hatasi atar örnek : ID_ALREADY_USED
    // synchronized = aynı anda iki kez connect çağrılmasın diye var 

    public synchronized void connect(String host, int port, String id) throws IOException {
        if (isConnected()) throw new IllegalStateException("Zaten bağlı");
        closing = false;
        pdfSupported = false;                   // her bağlantıda yeniden sorulur
        socket = new Socket(host, port);

        try {
            // Küçük çerçeveler beklemeden gitsin (Nagle kapalı) , ölçüm için gerekli kisim
            socket.setTcpNoDelay(true);
            // FrameCodec.write her çerçeveden sonra zaten flush yaptığı için mesajlar tamponda kalmaz
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            clientId = register(id);
            announcePdfSupport();
        } catch (IOException | RuntimeException e) {
            socket.close();
            throw e;
        }

        startReader();
    }
    // tek cevaplı return bekler HELLO yollanır ve WELCOME veya ERROR bekler 
    private String register(String id) throws IOException {
        send(new Frame(MessageType.HELLO, id.getBytes(StandardCharsets.UTF_8)));

        // Sunucunun cevabını oku null = sunucu bağlantıyı kapattı demektir
        Frame reply = FrameCodec.read(in);
        if (reply == null) throw new IOException("Sunucu kayıt sırasında bağlantıyı kapattı");

        String body = new String(reply.payload(), StandardCharsets.UTF_8);
        return switch (reply.type()) {
            case WELCOME -> body;
            case ERROR -> throw new ProtocolException(body);
            default -> throw new ProtocolException("Beklenmeyen yanıt: " + reply.type());
        };
    }

    // Sunucuya "PDF destekliyorum" der , Cevap burada beklenmez , handle içinde işlenir
    private void announcePdfSupport() throws IOException {
        send(new Frame(MessageType.CAPABILITIES, new byte[] { CAP_PDF }));
    }

    // Alıcıya metin yollar gecersiz alıcı kimliğinde IllegalArgumentException fırlatır

    public void sendText(String recipient, String text) throws IOException {
        send(new Frame(MessageType.TEXT, new TextPayload(recipient, text).encode()));
    }

    // Alıcıya PDF yollar, dosyanın tamamı sunucuya yazılınca döner
    // Dosya uygun değilse IOException, sunucu reddederse hata koduyla ProtocolException atar
    // Son parçadan sonra gelen hata ClientListener.onServerError ile bildirilir
    public void sendPdf(String recipient, Path file) throws IOException {
        synchronized (pdfLock) {
            if (!isConnected()) throw new IllegalStateException("Bağlı değil");
            if (!pdfSupported) throw new IOException("Sunucu PDF aktarımını kabul etmedi");
            pdfError = null;
            new PdfSender(this::send, () -> pdfError).send(recipient, file);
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
        Thread reader = new Thread(this::readLoop, "server-reader-" + clientId);
        reader.setDaemon(true);
        reader.start();
    }

    //thread in isini yap (çerceve geldikte oku ve ClientListener ile bildir)
    private void readLoop() {
        String reason = "Sunucu bağlantıyı kapattı";
        try {
            Frame frame;

            // NOT : FrameCodec.read null dönerse sunucu bağlantıyı kapatmıştır, döngü biter
            while ((frame = FrameCodec.read(in)) != null) {
                handle(frame);
            }
        } catch (IOException e) {
            //Bağlanti hatasını tutan alan
            reason = "Bağlantı hatası: " + e.getMessage();
        } finally {
            try { socket.close(); } catch (IOException ignored) {}      //dosya tam gelmediyse kalanı siler , hata döndürür
            failPdf("Bağlantı kapandı, dosya yarım kaldı");
            listener.onDisconnected(closing ? null : reason);
        }
    }

    private void handle(Frame frame) {
        switch (frame.type()) {
            case FROM -> {
                try {
                    TextPayload msg = TextPayload.decode(frame.payload());
                    listener.onMessage(msg.id(), msg.text());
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
                String code = new String(frame.payload(), StandardCharsets.UTF_8);
                if (PDF_ERRORS.contains(code)) pdfError = code;     
                listener.onServerError(code);                       // süren PDF gönderimi durur        
            }
            case FILE_START -> startPdf(frame);
            case FILE_CHUNK -> appendPdf(frame);        
            case FILE_END -> finishPdf(frame);
            default -> listener.onServerError("UNEXPECTED_FRAME_" + frame.type());
        }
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
    private void finishPdf(Frame frame) {
        if (pdfReceiver == null) return;
        try {
            Path checked = pdfReceiver.finish(FileEndPayload.decode(frame.payload()));
            Path saved = incomingSaver.save(checked, incomingPdf.fileName());
            String from = incomingPdf.peerId();
            clearPdf();
            listener.onPdfReceived(from, saved);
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


    //  synchronized = iki gönderim aynı anda olursa baytları birbirine karışmasın diye var
    //  Bir çerçeveyi sunucuya yazdirir
    private synchronized void send(Frame frame) throws IOException {
        if (out == null) throw new IllegalStateException("Bağlı değil");
        FrameCodec.write(out, frame);
    }

    @Override
    public void close() throws IOException {
        disconnect();
    }
}
