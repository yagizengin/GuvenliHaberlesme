package com.ktu.haberlesme.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ProtocolException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.ktu.haberlesme.crypto.KeyExchange;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;
import com.ktu.haberlesme.crypto.SessionCrypto;
import com.ktu.haberlesme.crypto.SessionCrypto.Role;
import com.ktu.haberlesme.crypto.SessionKeys;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameChannel;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.Transcript;
import com.ktu.haberlesme.server.ClientHandler;
import com.ktu.haberlesme.server.ClientRegistry;

/**
 * Istemci el sikismasini once gercek sunucu koduna (ClientHandler), sonra kurala
 * uymayan sahte bir sunucuya karsi yerel soket uzerinden dener.
 */
@Timeout(20)
class SecureHandshakeTest {
    private static final Frame HELLO = new Frame(MessageType.HELLO, utf8("melih"));
    private static final Frame WELCOME = new Frame(MessageType.WELCOME, utf8("melih"));

    private ExecutorService threads;
    private Socket client;
    private Socket server;
    private DataInputStream in;
    private DataOutputStream out;

    @BeforeEach
    void connect() throws IOException {
        threads = Executors.newCachedThreadPool();
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            client = new Socket(listener.getInetAddress(), listener.getLocalPort());
            server = listener.accept();
        }
        client.setTcpNoDelay(true);
        in = input(client);
        out = output(client);
    }

    @AfterEach
    void disconnect() throws IOException {
        client.close();
        server.close();
        threads.shutdownNow();
    }

    // Gercek sunucu

    @ParameterizedTest
    @EnumSource(Method.class)
    void realServerAcceptsHandshakeAndProtectedFrames(Method method) throws Exception {
        Frame welcome = registerWithRealServer(true);

        try (SessionCrypto session = new SecureHandshake(in, out).establish(HELLO, welcome, method)) {
            // Iki kayit, iki yonde sayacin da ilerledigini gosterir
            FrameCodec.write(out, session.protect(new Frame(MessageType.CAPABILITIES, new byte[] {1})));
            Frame capabilities = session.unprotect(FrameCodec.read(in));
            assertEquals(MessageType.CAPABILITIES, capabilities.type());
            assertArrayEquals(new byte[] {1}, capabilities.payload());

            FrameCodec.write(out, session.protect(new Frame(MessageType.CAPABILITIES, new byte[] {1})));
            Frame error = session.unprotect(FrameCodec.read(in));
            assertEquals(MessageType.ERROR, error.type());
            assertArrayEquals(utf8("INVALID_CAPABILITIES"), error.payload());
        }
    }

    @Test
    void plainServerReportsModeMismatch() throws Exception {
        Frame welcome = registerWithRealServer(false);
        assertFailure("MODE_MISMATCH", welcome, Method.ECDH);
    }

    @ParameterizedTest
    @EnumSource(Method.class)
    void realServerRejectsDifferentTranscript(Method method) throws Exception {
        registerWithRealServer(true);
        // Istemci sunucunun yolladigindan farkli bir WELCOME gormus gibi davranir
        Frame changed = new Frame(MessageType.WELCOME, utf8("baska"));
        assertFailure("KEY_CONFIRM_FAILED", changed, method);
    }

    // Sahte sunucu

    @ParameterizedTest
    @EnumSource(Method.class)
    void changedServerTagIsRejected(Method method) throws Exception {
        Future<?> fake = fakeServer((reader, writer) -> {
            Confirmation confirmation = exchangeKeys(reader, writer, method);
            byte[] tag = confirmation.serverTag();
            tag[tag.length - 1] ^= 0x01;
            FrameCodec.write(writer, new Frame(MessageType.KEY_READY, tag));
        });
        assertFailure("KEY_CONFIRM_FAILED", WELCOME, method);
        fake.get(10, TimeUnit.SECONDS);
    }

    @Test
    void clientsOwnTagIsNotAcceptedAsServerTag() throws Exception {
        Future<?> fake = fakeServer((reader, writer) -> {
            Confirmation confirmation = exchangeKeys(reader, writer, Method.ECDH);
            FrameCodec.write(writer, confirmation.clientReady());
        });
        assertFailure("KEY_CONFIRM_FAILED", WELCOME, Method.ECDH);
        fake.get(10, TimeUnit.SECONDS);
    }

    @Test
    void shortServerTagIsRejected() throws Exception {
        Future<?> fake = fakeServer((reader, writer) -> {
            exchangeKeys(reader, writer, Method.ECDH);
            FrameCodec.write(writer, new Frame(MessageType.KEY_READY, new byte[0]));
        });
        assertFailure("KEY_CONFIRM_FAILED", WELCOME, Method.ECDH);
        fake.get(10, TimeUnit.SECONDS);
    }

    @Test
    void otherFrameInsteadOfServerTagIsRejected() throws Exception {
        Future<?> fake = fakeServer((reader, writer) -> {
            Confirmation confirmation = exchangeKeys(reader, writer, Method.ECDH);
            FrameCodec.write(writer, new Frame(MessageType.FROM, confirmation.serverTag()));
        });
        assertFailure("KEY_CONFIRM_FAILED", WELCOME, Method.ECDH);
        fake.get(10, TimeUnit.SECONDS);
    }

    @Test
    void serverErrorInsteadOfPublicKeyKeepsItsCode() throws Exception {
        Future<?> fake = fakeServer((reader, writer) -> {
            FrameCodec.read(reader);
            FrameCodec.write(writer, new Frame(MessageType.ERROR, utf8("UNSUPPORTED_KEY_METHOD")));
        });
        assertFailure("UNSUPPORTED_KEY_METHOD", WELCOME, Method.RSA_2048);
        fake.get(10, TimeUnit.SECONDS);
    }

    @Test
    void serverErrorInsteadOfConfirmationKeepsItsCode() throws Exception {
        Future<?> fake = fakeServer((reader, writer) -> {
            exchangeKeys(reader, writer, Method.RSA_2048);
            FrameCodec.write(writer, new Frame(MessageType.ERROR, utf8("KEY_EXCHANGE_FAILED")));
        });
        assertFailure("KEY_EXCHANGE_FAILED", WELCOME, Method.RSA_2048);
        fake.get(10, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @EnumSource(Method.class)
    void invalidPublicKeyIsRejected(Method method) throws Exception {
        Future<?> fake = fakeServer((reader, writer) -> {
            FrameCodec.read(reader);
            FrameCodec.write(writer, new Frame(MessageType.KEY_PUBLIC, new byte[] {1, 2, 3}));
        });
        assertFailure("KEY_EXCHANGE_FAILED", WELCOME, method);
        fake.get(10, TimeUnit.SECONDS);
    }

    @Test
    void closedConnectionBeforePublicKeyIsReported() throws Exception {
        fakeServer((reader, writer) -> {
            FrameCodec.read(reader);
            server.close();
        });
        assertThrows(EOFException.class,
            () -> new SecureHandshake(in, out).establish(HELLO, WELCOME, Method.ECDH));
    }

    @Test
    void closedConnectionBeforeConfirmationIsReported() throws Exception {
        fakeServer((reader, writer) -> {
            exchangeKeys(reader, writer, Method.ECDH);
            server.close();
        });
        assertThrows(EOFException.class,
            () -> new SecureHandshake(in, out).establish(HELLO, WELCOME, Method.ECDH));
    }

    @ParameterizedTest
    @EnumSource(Method.class)
    void firstFrameIsKeyStartWithMethodId(Method method) throws Exception {
        Future<byte[]> first = threads.submit(() -> {
            byte[] bytes = server.getInputStream().readNBytes(7);
            server.close();
            return bytes;
        });
        assertThrows(IOException.class,
            () -> new SecureHandshake(in, out).establish(HELLO, WELCOME, method));

        byte id = (byte) (method.ordinal() + 1);
        assertArrayEquals(new byte[] {0, 0, 0, 3, 2, 11, id}, first.get(10, TimeUnit.SECONDS));
    }

    @Test
    void unbufferedInputIsRejected() {
        InputStream unbuffered = new InputStream() {
            @Override
            public int read() {
                return -1;
            }
        };
        assertThrows(IllegalArgumentException.class,
            () -> new SecureHandshake(new DataInputStream(unbuffered), out));
    }

    // Yardimcilar

    private interface Script {
        void run(DataInputStream reader, DataOutputStream writer) throws Exception;
    }

    /** Sahte sunucunun el sikisma sonunda elinde olanlar. */
    private record Confirmation(Frame clientReady, byte[] serverTag) {}

    private void assertFailure(String code, Frame welcome, Method method) {
        ProtocolException failure = assertThrows(ProtocolException.class,
            () -> new SecureHandshake(in, out).establish(HELLO, welcome, method));
        assertEquals(code, failure.getMessage());
    }

    private Frame registerWithRealServer(boolean secure) throws IOException {
        threads.submit(new ClientHandler(server, new ClientRegistry(), secure));
        FrameCodec.write(out, HELLO);
        Frame welcome = FrameCodec.read(in);
        assertEquals(MessageType.WELCOME, welcome.type());
        return welcome;
    }

    private Future<?> fakeServer(Script script) {
        return threads.submit(() -> {
            script.run(input(server), output(server));
            return null;
        });
    }

    /** Istemcinin KEY_READY cercevesine kadar kurala uygun davranir. */
    private static Confirmation exchangeKeys(DataInputStream reader, DataOutputStream writer,
            Method method) throws Exception {
        Transcript transcript = new Transcript();
        transcript.add(HELLO);
        transcript.add(WELCOME);
        transcript.add(FrameCodec.read(reader));
        SessionKeys keys = KeyExchange.forMethod(method)
            .establishServer(new FrameChannel(reader, writer, transcript));
        byte[] digest = transcript.digest();

        Frame ready = FrameCodec.read(reader);
        assertEquals(MessageType.KEY_READY, ready.type());
        assertArrayEquals(SessionCrypto.confirmTag(keys, Role.CLIENT, digest), ready.payload());
        return new Confirmation(ready, SessionCrypto.confirmTag(keys, Role.SERVER, digest));
    }

    private static DataInputStream input(Socket socket) throws IOException {
        return new DataInputStream(new BufferedInputStream(socket.getInputStream()));
    }

    private static DataOutputStream output(Socket socket) throws IOException {
        OutputStream buffered = new BufferedOutputStream(socket.getOutputStream());
        return new DataOutputStream(buffered);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
