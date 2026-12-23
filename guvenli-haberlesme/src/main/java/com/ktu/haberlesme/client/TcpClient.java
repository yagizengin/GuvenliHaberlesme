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
import java.util.Objects;

import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.TextPayload;


 
//Konsoldan Bağımsız Web için kullanılabilir tcpClient islem kısmı
// NOT : bütün ağ işini yapar (bağlan , kayıt , sms gonderme , quit ) 
//Ekrana hiçbir şey yazdirmaz. Gelen mesajları ClientListener ile gosterir
 
public class TcpClient implements Closeable {
    private final ClientListener listener;

    private Socket socket;                      // sunucu ile baglantiyi socket yapar
    private DataInputStream in;
    private DataOutputStream out;
    private String clientId;
    private volatile boolean closing;

    public TcpClient(ClientListener listener) {
        this.listener = Objects.requireNonNull(listener, "listener");
    }

    // Sunucuya bağlanır ve kayıt olursak , Başarılı okunur arka planda okuma baslanir
    // Sunucu kaydı reddederse ProtocolException hatasi atar örnek : ID_ALREADY_USED
    // synchronized = aynı anda iki kez connect çağrılmasın diye var 

    public synchronized void connect(String host, int port, String id) throws IOException {
        if (isConnected()) throw new IllegalStateException("Zaten bağlı");
        closing = false;
        socket = new Socket(host, port);

        try {
            // Küçük çerçeveler beklemeden gitsin (Nagle kapalı) , ölçüm için gerekli kisim
            socket.setTcpNoDelay(true);
            // FrameCodec.write her çerçeveden sonra zaten flush yaptığı için mesajlar tamponda kalmaz
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            clientId = register(id);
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

    // Alıcıya metin yollar gecersiz alıcı kimliğinde IllegalArgumentException  

    public void sendText(String recipient, String text) throws IOException {
        send(new Frame(MessageType.TEXT, new TextPayload(recipient, text).encode()));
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
            try { socket.close(); } catch (IOException ignored) {}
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
            case ERROR -> listener.onServerError(new String(frame.payload(), StandardCharsets.UTF_8));
            default -> listener.onServerError("UNEXPECTED_FRAME_" + frame.type());
        }
    }


    //  synchronized = iki gönderim aynı anda olursa baytları birbirine karışmasın diye var
    //  Bir çerçeveyi sunucuya yazardirir
    private synchronized void send(Frame frame) throws IOException {
        if (out == null) throw new IllegalStateException("Bağlı değil");
        FrameCodec.write(out, frame);
    }

    @Override
    public void close() throws IOException {
        disconnect();
    }
}
