package com.ktu.haberlesme.client;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.ProtocolException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Objects;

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

/**
 * Guvenli el sikismanin istemci tarafi (PROTOCOL.md 2.2).
 *
 * <p>HELLO/WELCOME bittikten sonra, okuma thread'i baslamadan once cagrilir.
 * Soketi kapatmak ve toplam 10 saniyelik siniri uygulamak soketin sahibine
 * aittir. {@link #establish} hata atarsa baglanti kapatilmalidir.
 */
public final class SecureHandshake {
    private static final int HEADER_BYTES = 6;

    private final DataInputStream in;
    private final DataOutputStream out;
    private final Transcript transcript = new Transcript();
    private long generationNanos = -1;

    /** in, mark/reset desteklemeli (BufferedInputStream uzerine kurulu olmali). */
    public SecureHandshake(DataInputStream in, DataOutputStream out) {
        if (!in.markSupported()) {
            throw new IllegalArgumentException("Input stream must support mark/reset");
        }
        this.in = in;
        this.out = Objects.requireNonNull(out, "out");
    }

    /**
     * Anahtarlari kurar ve iki yonde dogrular. Her baglantida bir kez cagrilir.
     *
     * @param hello   gonderilen HELLO cercevesi
     * @param welcome sunucudan gelen WELCOME cercevesi
     * @throws ProtocolException sunucu hata yollarsa mesaji sunucunun hata kodudur
     */
    public SessionCrypto establish(Frame hello, Frame welcome, Method method) throws IOException {
        transcript.add(hello);
        transcript.add(welcome);

        Frame start = new Frame(MessageType.KEY_START, new byte[] {method.id()});
        FrameCodec.write(out, start);
        transcript.add(start);

        SessionKeys keys = exchangeKeys(method);
        boolean confirmed = false;
        try {
            // KEY_READY cerceveleri ozete girmez, iki etiket ayni ozetle hesaplanir
            byte[] digest = transcript.digest();
            byte[] clientTag = SessionCrypto.confirmTag(keys, Role.CLIENT, digest);
            FrameCodec.write(out, new Frame(MessageType.KEY_READY, clientTag));

            checkServerTag(SessionCrypto.confirmTag(keys, Role.SERVER, digest));
            confirmed = true;
            return new SessionCrypto(keys, Role.CLIENT);
        } finally {
            if (!confirmed) keys.destroy();
        }
    }

    /** Istemcinin anahtar uretim suresi. {@link #establish} basariyla bitmeden once -1 olabilir. */
    public long generationNanos() {
        return generationNanos;
    }

    private SessionKeys exchangeKeys(Method method) throws IOException {
        FrameChannel frames = new FrameChannel(in, out, transcript);
        KeyExchange.Channel channel = new KeyExchange.Channel() {
            @Override
            public void send(KeyExchange.Step step, byte[] payload) throws IOException {
                frames.send(step, payload);
            }

            @Override
            public byte[] receive(KeyExchange.Step expected) throws IOException {
                throwIfServerError();
                return frames.receive(expected);
            }

            @Override
            public void keyGenerated(long nanos) {
                generationNanos = nanos;
            }
        };

        try {
            return KeyExchange.forMethod(method).establishClient(channel);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw failure("KEY_EXCHANGE_FAILED", e);
        }
    }

    private void checkServerTag(byte[] expected) throws IOException {
        throwIfServerError();
        Frame ready = FrameCodec.read(in);
        if (ready == null) throw new EOFException("Connection closed during key confirmation");
        if (ready.type() != MessageType.KEY_READY || !MessageDigest.isEqual(expected, ready.payload())) {
            throw failure("KEY_CONFIRM_FAILED", null);
        }
    }

    /**
     * Sunucu el sikisma bitmeden ERROR cercevesini acik yollar. FrameChannel bunu
     * yalnizca beklenmeyen cerceve sayar, hata kodu kaybolmasin diye siradaki
     * cercevenin turune onceden bakilir.
     */
    private void throwIfServerError() throws IOException {
        in.mark(HEADER_BYTES);
        byte[] header = in.readNBytes(HEADER_BYTES);
        in.reset();

        if (header.length == HEADER_BYTES
                && header[HEADER_BYTES - 1] == MessageType.ERROR.getCode()) {
            Frame error = FrameCodec.read(in);
            throw new ProtocolException(new String(error.payload(), StandardCharsets.UTF_8));
        }
    }

    private static ProtocolException failure(String code, Exception cause) {
        ProtocolException failure = new ProtocolException(code);
        failure.initCause(cause);
        return failure;
    }
}
