// \Nealyen
package com.ktu.haberlesme.client;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.TextPayload;
import com.ktu.haberlesme.server.ClientHandler;
import com.ktu.haberlesme.server.ClientRegistry;

// İstemcinin PDF desteğini bildirmesini ve sunucunun cevabını işlemesi denenir
@Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class TcpClientCapabilitiesTest {

    private ServerSocket listener;

    @BeforeEach
    void sunucuyuAc() throws IOException {
        // Port 0 = boş bir port seçilir , 1881 de açık sunucu varsa çakışmaz
        listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    }

    @AfterEach
    void sunucuyuKapat() throws IOException {
        listener.close();
    }

    // Kayıttan sonraki ilk mesaj CAPABILITIES, çalışması için içeriğin 0x01 olması gerekir
    @Test
    void kayittanSonraPdfDestegiBildirilir() throws Exception {
        try (TcpClient client = new TcpClient(new Recorder());
             FakeServer server = connect(client)) {
            assertEquals(MessageType.CAPABILITIES, server.firstFrame.type());
            assertArrayEquals(new byte[] { 0x01 }, server.firstFrame.payload());
        }
    }

    // Sunucu 0x01 dönerse true , cevap gelmeden önce false
    @Test
    void sunucuKabulEdinceTrue() throws Exception {
        Recorder recorder = new Recorder();
        try (TcpClient client = new TcpClient(recorder);
             FakeServer server = connect(client)) {
            assertFalse(client.isPdfSupported());

            server.sendCapabilities(0x01);
            server.sendText("yagiz", "cevap işlendi");

            assertEquals("yagiz: cevap işlendi", recorder.nextMessage());
            assertTrue(client.isPdfSupported());
        }
    }

    // Sunucu 0x00 dönerse false kalır , mesajlaşma sürer
    @Test
    void sunucuKabulEtmeyinceFalse() throws Exception {
        Recorder recorder = new Recorder();
        try (TcpClient client = new TcpClient(recorder);
             FakeServer server = connect(client)) {
            server.sendCapabilities(0x00);
            server.sendText("yagiz", "cevap işlendi");

            assertEquals("yagiz: cevap işlendi", recorder.nextMessage());
            assertFalse(client.isPdfSupported());
        }
    }

    // CAPABILITIES cevabından önce gelen metin kaybolmamalı
    @Test
    void cevaptanOnceGelenMesajKaybolmaz() throws Exception {
        Recorder recorder = new Recorder();
        try (TcpClient client = new TcpClient(recorder);
             FakeServer server = connect(client)) {
            server.sendText("yagiz", "önce");
            server.sendCapabilities(0x01);
            server.sendText("yagiz", "sonra");

            assertEquals("yagiz: önce", recorder.nextMessage());
            assertEquals("yagiz: sonra", recorder.nextMessage());
            assertTrue(client.isPdfSupported());
        }
    }

    // Yağız ın gerçek sunucu koduyla , iki istemci de PDF destekli olur , metin iki yönde de gider
    @Test
    void gercekSunucuylaMesajlasmaCalisir() throws Exception {
        ClientRegistry registry = new ClientRegistry();
        Recorder resulRecorder = new Recorder();
        Recorder yagizRecorder = new Recorder();

        try (TcpClient resul = new TcpClient(resulRecorder);
             TcpClient yagiz = new TcpClient(yagizRecorder)) {
            connectToRealServer(resul, "resul", registry);
            connectToRealServer(yagiz, "yagiz", registry);

            resul.sendText("yagiz", "Merhaba ığüşöç");
            assertEquals("resul: Merhaba ığüşöç", yagizRecorder.nextMessage());
            yagiz.sendText("resul", "Selam");
            assertEquals("yagiz: Selam", resulRecorder.nextMessage());

            // Sunucunun CAPABILITIES cevabı işlenene kadar bekle
            waitUntilSupported(resul);
            waitUntilSupported(yagiz);
            assertTrue(resulRecorder.errors.isEmpty());
            assertTrue(yagizRecorder.errors.isEmpty());
        }
    }

    // --- Yardımcılar ---

    // İstemciyi sahte sunucuya bağlar, kayıt bitince geri döner
    private FakeServer connect(TcpClient client) throws Exception {
        FakeServer server = new FakeServer(client);
        server.start();
        client.connect("127.0.0.1", listener.getLocalPort(), "resul");
        server.join();
        if (server.failure != null) throw server.failure;
        return server;
    }

    private void connectToRealServer(TcpClient client, String id, ClientRegistry registry) throws Exception {
        Thread accept = new Thread(() -> {
            try {
                new Thread(new ClientHandler(listener.accept(), registry)).start();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        accept.start();
        client.connect("127.0.0.1", listener.getLocalPort(), id);
        accept.join();
    }

    private static void waitUntilSupported(TcpClient client) throws InterruptedException {
        while (!client.isPdfSupported()) Thread.sleep(10);
    }

    // Tek istemcilik sahte sunucu , HELLO yu kabul eder, sonraki ilk mesajı saklar
    private class FakeServer extends Thread implements AutoCloseable {
        private final TcpClient client;
        private Socket socket;
        private DataOutputStream out;
        private Frame firstFrame;
        private Exception failure;

        FakeServer(TcpClient client) {
            this.client = client;
        }

        @Override
        public void run() {
            try {
                socket = listener.accept();
                DataInputStream in = new DataInputStream(socket.getInputStream());
                out = new DataOutputStream(socket.getOutputStream());

                Frame hello = FrameCodec.read(in);
                FrameCodec.write(out, new Frame(MessageType.WELCOME, hello.payload()));
                firstFrame = FrameCodec.read(in);
            } catch (Exception e) {
                failure = e;
            }
        }

        void sendCapabilities(int flags) throws IOException {
            FrameCodec.write(out, new Frame(MessageType.CAPABILITIES, new byte[] { (byte) flags }));
        }

        void sendText(String from, String text) throws IOException {
            FrameCodec.write(out, new Frame(MessageType.FROM, new TextPayload(from, text).encode()));
        }

        @Override
        public void close() throws IOException {
            // Önce istemci QUIT ile çıkar, yoksa kapanmış sokete yazıp hata verebilir
            client.close();
            socket.close();
        }
    }

    // Gelen mesajları ve hataları sırayla saklar
    private static class Recorder implements ClientListener {
        private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> errors = new LinkedBlockingQueue<>();

        String nextMessage() throws InterruptedException {
            return messages.poll(5, TimeUnit.SECONDS);
        }

        @Override
        public void onMessage(String from, String text) {
            messages.add(from + ": " + text);
        }

        @Override
        public void onServerError(String code) {
            errors.add(code);
        }

        @Override
        public void onDisconnected(String reason) {
        }
    }
}
