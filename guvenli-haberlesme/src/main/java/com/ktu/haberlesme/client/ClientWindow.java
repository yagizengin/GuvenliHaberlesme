    // \Nealyen
package com.ktu.haberlesme.client;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.net.ProtocolException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.filechooser.FileNameExtensionFilter;

import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;

// Butonlu pencere , ağ işini TcpClient yapar , bu sınıf sadece ekranı yönetir
// Swing kuralı: ekran sadece Swing in kendi thread'inde değişir , ağ işi ise başka thread de çalışır


public class ClientWindow implements ClientListener {

    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final String DEFAULT_PORT = "1881";

    // Bağlantı türleri , sırası methodAt ile aynı olmalı. Terminal istemcisi de bunu kullanır
    static final List<String> CONNECTION_TYPES = List.of("RSA", "DH", "ECDH", "ML-KEM", "Şifresiz");

    private final TcpClient client = new TcpClient(this);

    // Ağ işleri burada sırayla çalışır , pencere donmaz
    private final ExecutorService network = backgroundThread();

    // PDF ayrı yollanır , büyük dosya giderken mesaj yazılabilir
    private final ExecutorService pdfSending = backgroundThread();

    private final JFrame frame = new JFrame("Güvenli Haberleşme");
    private final JComboBox<String> hostBox = new JComboBox<>(new String[] { DEFAULT_HOST });
    private final JButton findButton = new JButton("Sunucu bul");
    private final JTextField portField = new JTextField(DEFAULT_PORT, 5);
    private final JTextField idField = new JTextField(10);
    private final JComboBox<String> typeBox = new JComboBox<>(CONNECTION_TYPES.toArray(new String[0]));
    private final JButton connectButton = new JButton("Bağlan");
    private final JTextArea chatArea = new JTextArea(18, 60);
    private final JTextField recipientField = new JTextField(10);
    private final JTextField messageField = new JTextField(24);
    private final JButton sendButton = new JButton("Gönder");
    private final JButton pdfButton = new JButton("PDF ekle");
    private final JLabel attachedLabel = new JLabel();
    private final JButton removeButton = new JButton("Kaldır");
    private final JPanel attachedRow = row(attachedLabel, removeButton);
    private final JLabel statusLabel = new JLabel("Bağlı değil");
    private final JFileChooser pdfChooser = new JFileChooser();
    private final JLabel folderLabel = new JLabel();
    private final JButton folderButton = new JButton("Değiştir");
    private final JFileChooser folderChooser = new JFileChooser();

    // Bu altı alanı sadece Swing thread i kullanır
    private boolean connected;
    private boolean busy;               // bağlanma , çıkış ya da sunucu arama sürüyor
    private boolean pdfGoing;           // PDF gönderimi sürüyor
    private boolean windowClosing;
    private Path attachedPdf;           // Gönder e basılınca yollanacak PDF , yoksa null
    private Path lastPdf;               // son yollanan PDF , sonradan hata gelirse yeniden eklenir

    // PDF giderken sunucudan hata geldiyse true , "gönderildi" yazmaz (iki thread kullanır)
    private volatile boolean errorArrived;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                // Pencere Windows ta Windows , Mac te Mac gibi görünür
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // Olmazsa Java nın kendi görünümü kalır
            }
            new ClientWindow().show();
        });
    }

    // Program kapanınca kendiliğinden biten (daemon) tek bir thread var
    private static ExecutorService backgroundThread() {
        return Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().factory());
    }

    // ---------- Pencere ----------

    private void show() {
        chatArea.setEditable(false);
        chatArea.setLineWrap(true);
        chatArea.setWrapStyleWord(true);
        pdfChooser.setFileFilter(new FileNameExtensionFilter("PDF dosyaları", "pdf"));

        hostBox.setEditable(true);                                  // adres elle de yazılabilir
        hostBox.setPrototypeDisplayValue("255.255.255.255");        // kutunun genişliği
        findButton.addActionListener(e -> findServer());
        folderChooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        folderChooser.setDialogTitle("Gelen PDF lerin kaydedileceği klasör");
        folderButton.addActionListener(e -> chooseFolder());
        showFolder();

        connectButton.addActionListener(e -> {
            if (connected) disconnect();
            else connect();
        });
        sendButton.addActionListener(e -> sendMessage());
        idField.addActionListener(e -> connect());                  // Enter tuşunda bağlanır
        messageField.addActionListener(e -> sendMessage());         // Enter tuşunda gönderir
        pdfButton.addActionListener(e -> choosePdf());
        removeButton.addActionListener(e -> attach(null));

        // Pencere büyüyünce sadece mesaj kutusu uzar (weightx = 1)
        JPanel sendRow = new JPanel(new GridBagLayout());
        GridBagConstraints place = new GridBagConstraints();
        place.insets = new Insets(6, 4, 2, 4);
        place.fill = GridBagConstraints.HORIZONTAL;
        for (Component part : List.of(new JLabel("Alıcı:"), recipientField,
                new JLabel("Mesaj:"), messageField, sendButton, pdfButton)) {
            place.weightx = part == messageField ? 1 : 0;
            sendRow.add(part, place);
        }

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(attachedRow, BorderLayout.NORTH);        // sadece PDF ekliyken görünür
        bottom.add(sendRow, BorderLayout.CENTER);
        JPanel statusRow = new JPanel(new BorderLayout());
        statusRow.add(row(statusLabel), BorderLayout.WEST);
        statusRow.add(row(folderLabel, folderButton), BorderLayout.EAST);
        bottom.add(statusRow, BorderLayout.SOUTH);

        frame.add(row(new JLabel("Adres:"), hostBox, findButton, new JLabel("Port:"), portField,
                new JLabel("Kimlik:"), idField,
                new JLabel("Bağlantı:"), typeBox, connectButton), BorderLayout.NORTH);
        frame.add(new JScrollPane(chatArea), BorderLayout.CENTER);
        frame.add(bottom, BorderLayout.SOUTH);

        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                closeWindow();
            }
        });

        refresh("Bağlı değil");
        frame.pack();
        frame.setMinimumSize(frame.getSize());              // küçülünce butonlar kaybolmasın diye min size vardır
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        idField.requestFocusInWindow();
    }

    // Parçaları soldan sağa dizer
    private static JPanel row(Component... parts) {
        JPanel panel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        panel.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        for (Component part : parts) panel.add(part);
        return panel;
    }

    // Kutuları ve butonları duruma göre ayarlar
    private void refresh(String status) {
        boolean offline = !connected && !busy;
        hostBox.setEnabled(offline);
        findButton.setEnabled(offline);
        portField.setEnabled(offline);
        idField.setEnabled(offline);
        typeBox.setEnabled(offline);                        // tür sadece bağlanmadan önce seçilir
        connectButton.setEnabled(!busy);
        connectButton.setText(connected ? "Çık" : "Bağlan");

        boolean canSend = connected && !busy;
        recipientField.setEnabled(canSend);
        messageField.setEnabled(canSend);
        sendButton.setEnabled(canSend);
        pdfButton.setEnabled(canSend && !pdfGoing);
        attachedRow.setVisible(attachedPdf != null);
        if (attachedPdf != null) {
            attachedLabel.setText((pdfGoing ? "Gönderiliyor: " : "Ekli: ") + shortName(attachedPdf));
        }
        removeButton.setEnabled(!pdfGoing);
        statusLabel.setText(status);
    }

    // Sohbet alanına bir satır ekler , her thread den çağrılabilir
    private void write(String line) {
        SwingUtilities.invokeLater(() -> {
            chatArea.append(line + "\n");
            chatArea.setCaretPosition(chatArea.getDocument().getLength());     // en alta kaydırır
        });
    }

    // ---------- Bağlanma ve çıkış ----------

    // Yerel ağda sunucu arar , bulduğu adresleri adres kutusuna koyar
    private void findServer() {
        int port = readPort();
        if (port == -1) {
            write("Port 1-65535 arasında olmalı.");
            return;
        }

        busy = true;
        refresh("Sunucu aranıyor...");
        network.execute(() -> {
            try {
                List<String> found = ServerFinder.find(port);
                SwingUtilities.invokeLater(() -> showServers(found));
            } catch (IOException | InterruptedException | RuntimeException e) {
                write("Sunucu aranamadı: " + e.getMessage());
            }
            SwingUtilities.invokeLater(() -> {
                busy = false;
                refresh("Bağlı değil");
            });
        });
    }

    // Bulunamazsa kutudaki adres değişmez
    private void showServers(List<String> found) {
        if (found.isEmpty()) {
            write("Sunucu bulunamadı. Sunucu açık mı ve aynı ağda mısınız bak , adresi elle de yazabilirsin.");
            return;
        }
        hostBox.removeAllItems();
        for (String address : found) hostBox.addItem(address);
        hostBox.setSelectedIndex(0);
        write("Bulunan sunucu: " + String.join(" , ", found)
                + (found.size() > 1 ? "  (adres listesinden seç)" : ""));
    }

    // Listedeki sıraya göre anahtar yöntemi , Şifresiz için null
    static Method methodAt(int index) {
        return switch (index) {
            case 0 -> Method.RSA_2048;
            case 1 -> Method.DH_2048;
            case 2 -> Method.ECDH;
            case 3 -> Method.ML_KEM_768;
            default -> null;
        };
    }

    private void connect() {
        String host = hostBox.getEditor().getItem().toString().strip();
        String id = idField.getText().strip();
        int port = readPort();
        String type = (String) typeBox.getSelectedItem();
        Method method = methodAt(typeBox.getSelectedIndex());
        if (host.isEmpty() || id.isEmpty() || port == -1) {
            write("Adres ve kimlik boş olamaz , port 1-65535 arasında olmalı.");
            return;
        }

        busy = true;
        refresh("Bağlanıyor...");
        network.execute(() -> {
            try {
                client.connect(host, port, id, method);
                write("Bağlandı. Kimliğin: " + client.getClientId() + " , bağlantı: " + type);
            } catch (ProtocolException e) {
                write("Bağlantı reddedildi: " + explain(e.getMessage()));
            } catch (IOException | RuntimeException e) {
                write("Bağlanılamadı , sunucu açık mı ve adres doğru mu bak. (" + e.getMessage() + ")");
            }
            SwingUtilities.invokeLater(() -> {
                busy = false;
                connected = client.isConnected();
                refresh(connected ? "Bağlı: " + id + " (" + type + ")" : "Bağlı değil");
                if (connected) recipientField.requestFocusInWindow();       // imleç alıcı kutusuna geçer
            });
        });
    }

    // Port sayı değilse ya da aralık dışındaysa -1 
    private int readPort() {
        try {
            int port = Integer.parseInt(portField.getText().strip());
            return port >= 1 && port <= 65535 ? port : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // Bağlantı kapanınca onDisconnected çağrılır , ekranı o günceller
    private void disconnect() {
        busy = true;
        refresh("Çıkılıyor...");
        network.execute(() -> {
            try {
                client.disconnect();
            } catch (IOException ignored) {
                // Sunucu önce kapandıysa olur , bağlantı yine kapanır
            }
        });
    }

    // Çarpıya basılınca önce sunucudan çıkılır , sonra program kapanır
    private void closeWindow() {
        if (!connected) System.exit(0);
        windowClosing = true;
        disconnect();
        new Timer(2000, e -> System.exit(0)).start();       // sunucu takılırsa 2 saniye sonra yine kapanır
    }

    // ---------- Gönderme ----------

    // Önce mesaj , ardından ekli PDF gider. İkisinden biri de tek başına gönderilebilir
    private void sendMessage() {
        String to = recipientField.getText().strip();
        String text = messageField.getText().strip();
        Path pdf = pdfGoing ? null : attachedPdf;           // giden PDF ikinci kez yollanmaz
        if (to.isEmpty() || (text.isEmpty() && pdf == null)) {
            write("Alıcıyı yaz , sonra mesaj yaz ya da PDF ekle.");
            return;
        }

        lastPdf = null;
        if (!text.isEmpty()) {
            messageField.setText("");
            write("[ben -> " + to + "] " + text);
        }
        if (pdf != null) {
            pdfGoing = true;
            refresh(statusLabel.getText());
        }

        network.execute(() -> {
            boolean textSent = text.isEmpty() || sendText(to, text);
            if (pdf == null) return;
            // Mesaj gidemediyse PDF hiç yollanmaz
            if (textSent) pdfSending.execute(() -> pdfFinished(pdf, sendPdf(to, pdf)));
            else pdfFinished(pdf, false);
        });
    }

    // Arka planda çalışır , mesaj sunucuya yazıldıysa true döndürür
    private boolean sendText(String to, String text) {
        try {
            client.sendText(to, text);
            return true;
        } catch (IllegalArgumentException e) {
            write("Geçersiz alıcı kimliği: " + to);
        } catch (IOException | RuntimeException e) {
            write("Mesaj gönderilemedi: " + e.getMessage());
        }
        return false;
    }

    // Seçilen PDF hemen gitmez , sadece eklenir
    private void choosePdf() {
        if (pdfChooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        attach(pdfChooser.getSelectedFile().toPath());
    }

    // PDF i ekler , null verilirse ekli olanı kaldırır
    private void attach(Path pdf) {
        attachedPdf = pdf;
        lastPdf = null;
        refresh(statusLabel.getText());
        messageField.requestFocusInWindow();                // imleç mesaj kutusuna geçer
    }

    // Uzun dosya adı Kaldır butonunu ekrandan taşırmasın
    private static String shortName(Path pdf) {
        return shorten(pdf.getFileName().toString());
    }

    private static String shorten(String text) {
        return text.length() <= 50 ? text : text.substring(0, 47) + "...";
    }

    // PDF gittiyse ekten çıkar , gidemediyse ekli kalır
    private void pdfFinished(Path pdf, boolean sent) {
        SwingUtilities.invokeLater(() -> {
            pdfGoing = false;
            if (sent && !errorArrived) {
                attachedPdf = null;
                lastPdf = pdf;
                write("PDF sunucuya gönderildi: " + pdf.getFileName());
            } else {
                write("PDF ekli kaldı , tekrar gönderebilir ya da kaldırabilirsin.");
            }
            refresh(statusLabel.getText());
        });
    }

    // Hata PDF gittikten sonra geldiyse PDF i yeniden ekler
    private void attachAgain() {
        if (lastPdf == null || attachedPdf != null) return;
        attach(lastPdf);
        write("PDF ekli kaldı , tekrar gönderebilir ya da kaldırabilirsin.");
    }

    // Arka planda çalışır , dosya uygun mu kontrolünü PdfSender kısmı halleder
    private boolean sendPdf(String to, Path file) {
        errorArrived = false;
        write("[ben -> " + to + "] PDF gönderiliyor: " + file.getFileName());
        try {
            client.sendPdf(to, file);
            return true;
        } catch (ProtocolException e) {
            // Nedenini onServerError ya da onPdfNotDelivered zaten yazdı
            write("PDF gönderimi durdu: " + file.getFileName());
        } catch (IllegalArgumentException e) {
            write("Geçersiz alıcı kimliği: " + to);
        } catch (IOException | RuntimeException e) {
            write("PDF gönderilemedi: " + e.getMessage());
        }
        return false;
    }

    // ---------- Kayıt klasörü ----------

    // Seçilen klasör yazılabiliyorsa sonraki PDF ler oraya kaydedilir
    private void chooseFolder() {
        folderChooser.setCurrentDirectory(client.getPdfFolder().toFile());
        if (folderChooser.showDialog(frame, "Seç") != JFileChooser.APPROVE_OPTION) return;

        Path folder = folderChooser.getSelectedFile().toPath();
        network.execute(() -> {
            try {
                client.setPdfFolder(folder);
                write("Gelen PDF ler buraya kaydedilecek: " + folder);
                SwingUtilities.invokeLater(this::showFolder);
            } catch (IOException | RuntimeException e) {
                write("Bu klasöre kaydedilemiyor: " + folder + "  Eski klasör kullanılıyor.");
            }
        });
    }

    // Uzun yolun sadece sonu görünür , fareyle üstünde durunca tamamı çıkar
    private void showFolder() {
        String folder = client.getPdfFolder().toString();
        String end = folder.length() <= 40 ? folder : "..." + folder.substring(folder.length() - 37);
        folderLabel.setText("Kayıt klasörü: " + end);
        folderLabel.setToolTipText(folder);
    }

    // ---------- TcpClient tan gelen bildirimler (okuma thread inde calısır) ----------

    @Override
    public void onMessage(String from, String text) {
        write("[" + from + "] " + text);
    }

    @Override
    public void onServerError(String code) {
        errorArrived = true;
        write("HATA: " + explain(code));
        SwingUtilities.invokeLater(this::attachAgain);
    }

    // Şifreli bağlantıda alıcı mesajı alınca gelir
    @Override
    public void onTextDelivered(String to, String text) {
        write("   iletildi -> " + to + ": " + shorten(text));
    }

    @Override
    public void onTextFailed(String to, String text, String code) {
        write("   İLETİLMEDİ -> " + to + ": " + shorten(text) + "  (" + explain(code) + ")");
    }

    // Şifreli bağlantıda alıcı PDF i kaydedince gelir
    @Override
    public void onPdfDelivered(String to, Path file) {
        write("   PDF iletildi -> " + to + ": " + file.getFileName());
        SwingUtilities.invokeLater(() -> {
            if (lastPdf == file) lastPdf = null;            // sonraki hata bu PDF i geri eklemesin
        });
    }

    @Override
    public void onPdfNotDelivered(String to, Path file, String code) {
        write("   PDF İLETİLMEDİ -> " + to + ": " + file.getFileName() + "  (" + explain(code) + ")");
        SwingUtilities.invokeLater(() -> keepPdf(file));
    }

    // İletilemeyen PDF ekli kalır , kullanıcı isterse tekrar yollar
    // == bilerek kullanıldı , aynı dosya yeniden seçildiyse o ayrı bir gönderimdir
    private void keepPdf(Path file) {
        if (pdfGoing && attachedPdf == file) {
            errorArrived = true;                            // gerisini pdfFinished yapar
        } else if (attachedPdf == null) {
            lastPdf = file;
            attachAgain();
        }
    }

    // Kaydedilen dosyanın tam yerini gösteriyo
    @Override
    public void onPdfReceived(String from, Path file) {
        write("[" + from + "] PDF gönderdi , kaydedildi: " + file);
    }

    @Override
    public void onPdfFailed(String from, String fileName, String reason) {
        write("[" + from + "] PDF alınamadı: " + fileName + " - " + reason);
    }

    // reason null ise kullanıcı kendisi çıktığı için
    @Override
    public void onDisconnected(String reason) {
        write(reason == null ? "Çıkış yapıldı." : reason);
        SwingUtilities.invokeLater(() -> {
            if (windowClosing) System.exit(0);
            connected = false;
            busy = false;
            refresh("Bağlı değil");
        });
    }

    // Sık görülen sunucu kodlarının Türkçesi , diğerleri olduğu gibi yazılıyor
    static String explain(String code) {
        return switch (code) {
            case "ID_ALREADY_USED" -> "Bu kimlik kullanılıyor , başka kimlik seç.";
            case "INVALID_CLIENT_ID" -> "Kimlik geçersiz. Harf , rakam , - ve _ olur , en fazla 32 karakter.";
            case "RECIPIENT_NOT_AVAILABLE" -> "Alıcı şu an bağlı değil.";
            case "RECIPIENT_FILE_NOT_SUPPORTED" -> "Alıcının programı PDF desteklemiyor.";
            case "MODE_MISMATCH" -> "Bağlantı türü sunucuyla uyuşmuyor. Sunucu şifresiz açıldıysa Şifresiz , değilse RSA , DH , ECDH ya da ML-KEM seç.";
            case "UNSUPPORTED_KEY_METHOD" -> "Sunucu bu anahtar yöntemini desteklemiyor.";
            case "KEY_EXCHANGE_FAILED" -> "Anahtar değişimi başarısız oldu.";
            case "KEY_CONFIRM_FAILED" -> "Anahtarlar iki tarafta aynı çıkmadı.";
            case "INVALID_SECURE_RECORD" -> "Şifreli veri bozuk geldi.";
            case "DELIVERY_TIMEOUT" -> "Alıcı 30 saniye içinde aldığını bildirmedi.";
            case "DELIVERY_UNAVAILABLE" -> "Alıcının bağlantısı koptu , alıp almadığı bilinmiyor.";
            case "INVALID_FILE_TRANSFER" -> "PDF sunucuya eksik ya da bozuk ulaştı.";
            case "FILE_TRANSFER_FAILED" -> "PDF alıcıya iletilemedi.";
            case "FORWARD_FAILED" -> "Alıcıya iletilemedi , bağlantısı kopmuş olabilir";
            default -> code;
        };
    }
}
