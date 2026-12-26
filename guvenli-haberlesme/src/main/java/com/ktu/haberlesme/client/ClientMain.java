// \Nealyen
package com.ktu.haberlesme.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.ProtocolException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;



//sadece konsol katmanı ClientListener'ı uygulayıp gelenleri ekrana yazar 
//konsolda calısmak için

// NOT: Web'e geçince bu dosyanın yerine aynı arayüzü uygulayan bir web sınıfı yazılır.

public class ClientMain implements ClientListener {

    // Varsayılan sunucu adresi ve portu (direkt enter ile geçilirse)

    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final int DEFAULT_PORT = 1881;

    private final PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
    private final BufferedReader console = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

    public static void main(String[] args) {
        new ClientMain().run();
    }

    private void run() {
        try {
            String host = ask("Sunucu adresi [" + DEFAULT_HOST + "]: ", DEFAULT_HOST);
            int port = Integer.parseInt(ask("Port [" + DEFAULT_PORT + "]: ", String.valueOf(DEFAULT_PORT)));
            String id = ask("Kullanıcı kimliği: ", "");
            if (id.isEmpty()) {
                out.println("Kimlik boş olamaz.");
                return;
            }

            int type = askConnectionType();
            Method method = ClientWindow.methodAt(type);

            TcpClient client = new TcpClient(this);
            client.connect(host, port, id, method);
            out.println("Kayıt tamam: " + client.getClientId() + " , bağlantı: " + ClientWindow.CONNECTION_TYPES.get(type));
            out.println("Mesaj için alici|metin yazın, çıkmak için /quit.");
            inputLoop(client);
        } catch (NumberFormatException e) {
            out.println("Geçersiz port.");
        } catch (ProtocolException e) {
            out.println("Bağlantı reddedildi: " + ClientWindow.explain(e.getMessage()));
        } catch (IOException e) {
            out.println("Bağlantı kurulamadı: " + e.getMessage());
        }
    }

    // Kullanıcının yazdığı satırları okuyup gönderen döngü
    private void inputLoop(TcpClient client) throws IOException {
        String line;
        while (client.isConnected() && (line = console.readLine()) != null) {
            line = line.strip();
            if (line.isEmpty()) continue;
            if (line.equalsIgnoreCase("/quit")) break;

            int sep = line.indexOf('|');
            if (sep <= 0 || sep == line.length() - 1) {
                out.println("Biçim: alici|mesaj");
                continue;
            }
            String to = line.substring(0, sep).strip();
            try {
                client.sendText(to, line.substring(sep + 1));
            } catch (IllegalArgumentException e) {
                out.println("Geçersiz alıcı kimliği: " + to);
            }
        }
        client.disconnect();
    }

    
    // clientListener gelen mesajlari yazdirir
    @Override
    public void onMessage(String from, String text) {
        out.println("[" + from + "] " + text);
    }

    // clientListener gelen hata kodunu yazdirir
    @Override
    public void onServerError(String code) {
        out.println("HATA: " + ClientWindow.explain(code));
    }

    // clientListener şifreli yollanan mesaj alıcıya ulaşınca yazdirir
    @Override
    public void onTextDelivered(String to, String text) {
        out.println("   iletildi -> " + to + ": " + text);
    }

    // clientListener şifreli yollanan mesaj ulaşmazsa nedenini yazdirir
    @Override
    public void onTextFailed(String to, String text, String code) {
        out.println("   İLETİLMEDİ -> " + to + ": " + text + "  (" + ClientWindow.explain(code) + ")");
    }

    // clientListener(Interface) gelen PDF in kaydedildiği yeri yazdirir 
    @Override
    public void onPdfReceived(String from, Path file) {
        out.println("[" + from + "] PDF gönderdi, kaydedildi: " + file);
    }

    // clientListener alınamayan PDF i ve nedenini yazdirir
    @Override
    public void onPdfFailed(String from, String fileName, String reason) {
        out.println("[" + from + "] PDF alınamadı: " + fileName + " - " + reason);
    }

    // clientListener baglanti koparsa yazdirir
    @Override
    public void onDisconnected(String reason) {
        if (reason == null) {
            out.println("Çıkış yapıldı.");
        } else {
            out.println(reason);
            System.exit(0);
        }
    }

    // Penceredeki seçimin aynısı , listedeki sırayı döndürür. Enter ile geçilirse RSA
    private int askConnectionType() throws IOException {
        int count = ClientWindow.CONNECTION_TYPES.size();
        for (int i = 0; i < count; i++) out.println((i + 1) + " = " + ClientWindow.CONNECTION_TYPES.get(i));
        while (true) {
            String answer = ask("Bağlantı türü [1]: ", "1");
            if (answer.matches("[1-" + count + "]")) return Integer.parseInt(answer) - 1;
            out.println("1-" + count + " arasında bir sayı yazın.");
        }
    }

    // Konsoldan bir satır sorar, boşsa varsayılanı döndürür (En baştaki sunucu ve port sorusu için)
    private String ask(String prompt, String def) throws IOException {
        out.print(prompt);
        String value = console.readLine();
        if (value == null || value.isBlank()) return def;
        return value.strip();
    }
}
