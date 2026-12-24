package com.ktu.haberlesme.crypto;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.ktu.haberlesme.crypto.KeyExchange.Step;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;
import com.ktu.haberlesme.crypto.MemoryChannel.Message;

/** Dort yontemin iki ucu bellek ici kanalla birbirine baglanarak denenir. */
class KeyExchangeTest {
    private static ExecutorService serverThreads;

    @BeforeAll
    static void startServerThreads() {
        serverThreads = Executors.newCachedThreadPool();
    }

    @AfterAll
    static void stopServerThreads() {
        serverThreads.shutdownNow();
    }

    /** Iki ucun sonucunu birlikte dondurur. Sunucu hatasi ExecutionException olarak gelir. */
    private record Result(SessionKeys server, SessionKeys client) {}

    private static Result run(KeyExchange exchange, MemoryChannel[] channels) throws Exception {
        Future<SessionKeys> server = serverThreads.submit(() -> exchange.establishServer(channels[0]));
        SessionKeys client = exchange.establishClient(channels[1]);
        return new Result(server.get(10, TimeUnit.SECONDS), client);
    }

    @ParameterizedTest
    @EnumSource(Method.class)
    void bothSidesDeriveTheSameThreeKeys(Method method) throws Exception {
        KeyExchange exchange = KeyExchange.forMethod(method);
        assertEquals(method, exchange.method());

        Result result = run(exchange, MemoryChannel.pair());

        assertEquals(method, result.server().method());
        assertEquals(method, result.client().method());
        assertEquals(16, result.client().aesKey().length);
        assertArrayEquals(result.server().aesKey(), result.client().aesKey());
        assertEquals(32, result.client().recordHmacKey().length);
        assertArrayEquals(result.server().recordHmacKey(), result.client().recordHmacKey());
        assertEquals(32, result.client().confirmKey().length);
        assertArrayEquals(result.server().confirmKey(), result.client().confirmKey());
    }

    @ParameterizedTest
    @EnumSource(Method.class)
    void everyConnectionGetsAFreshKey(Method method) throws Exception {
        KeyExchange exchange = KeyExchange.forMethod(method);
        byte[] first = run(exchange, MemoryChannel.pair()).client().aesKey();
        byte[] second = run(exchange, MemoryChannel.pair()).client().aesKey();
        assertFalse(Arrays.equals(first, second));
    }

    /**
     * Yolda tek bir bit degistirildiginde el sikisma ya hata vermeli ya da iki uc
     * farkli anahtar elde etmeli. Ayni anahtarla "basarili" bitmesi kabul edilmez.
     *
     * <p>Not: hangisinin olacagi yonteme gore degisir. RSA acik anahtari, DH acik
     * degeri ve ML-KEM acik anahtari/kapsulu bozuldugunda cogu zaman hata
     * olusmaz, iki uc sessizce farkli anahtarlarla devam eder. Bunu el sikisma
     * sirasinda yakalamanin yolu KEY_READY icinde anahtar onayidir.
     */
    @ParameterizedTest
    @EnumSource(Method.class)
    void tamperedServerMessageNeverYieldsMatchingKeys(Method method) throws Exception {
        assertRejectedOrMismatched(method,
            MemoryChannel.pair(MemoryChannel::flipLastByte, UnaryOperator.identity()));
    }

    @ParameterizedTest
    @EnumSource(Method.class)
    void tamperedClientMessageNeverYieldsMatchingKeys(Method method) throws Exception {
        assertRejectedOrMismatched(method,
            MemoryChannel.pair(UnaryOperator.identity(), MemoryChannel::flipLastByte));
    }

    private static void assertRejectedOrMismatched(Method method, MemoryChannel[] channels)
            throws Exception {
        Result result;
        try {
            result = run(KeyExchange.forMethod(method), channels);
        } catch (GeneralSecurityException rejectedByClient) {
            return;
        } catch (ExecutionException rejectedByServer) {
            assertInstanceOf(GeneralSecurityException.class, rejectedByServer.getCause());
            return;
        }
        assertFalse(Arrays.equals(result.server().aesKey(), result.client().aesKey()));
        assertFalse(Arrays.equals(result.server().recordHmacKey(), result.client().recordHmacKey()));
        assertFalse(Arrays.equals(result.server().confirmKey(), result.client().confirmKey()));
    }

    @Test
    void rsaServerRejectsTamperedEncryptedKey() {
        // OAEP bozulmus sifreli metni her zaman reddeder.
        MemoryChannel[] channels = MemoryChannel.pair(UnaryOperator.identity(), MemoryChannel::flipLastByte);
        ExecutionException failure = assertThrows(ExecutionException.class,
            () -> run(KeyExchange.forMethod(Method.RSA_2048), channels));
        assertInstanceOf(GeneralSecurityException.class, failure.getCause());
    }

    @Test
    void ecdhClientRejectsTamperedServerPoint() {
        // Degismis y koordinati egri uzerinde olmaz, nokta dogrulamasi reddeder.
        MemoryChannel[] channels = MemoryChannel.pair(MemoryChannel::flipLastByte, UnaryOperator.identity());
        serverThreads.submit(() -> KeyExchange.forMethod(Method.ECDH).establishServer(channels[0]));
        assertThrows(GeneralSecurityException.class,
            () -> KeyExchange.forMethod(Method.ECDH).establishClient(channels[1]));
    }

    @Test
    void ecdhServerRejectsTamperedClientPoint() {
        MemoryChannel[] channels = MemoryChannel.pair(UnaryOperator.identity(), MemoryChannel::flipLastByte);
        ExecutionException failure = assertThrows(ExecutionException.class,
            () -> run(KeyExchange.forMethod(Method.ECDH), channels));
        assertInstanceOf(GeneralSecurityException.class, failure.getCause());
    }

    @Test
    void mlKemTamperedCapsuleGivesDifferentKeyInsteadOfError() throws Exception {
        // ML-KEM "implicit rejection" uygular: bozuk kapsul hata atmaz, sunucu
        // rastgele gorunen farkli bir anahtar turetir.
        MemoryChannel[] channels = MemoryChannel.pair(UnaryOperator.identity(), MemoryChannel::flipLastByte);
        Result result = run(KeyExchange.forMethod(Method.ML_KEM_768), channels);
        assertFalse(Arrays.equals(result.server().aesKey(), result.client().aesKey()));
        assertFalse(Arrays.equals(result.server().recordHmacKey(), result.client().recordHmacKey()));
        assertFalse(Arrays.equals(result.server().confirmKey(), result.client().confirmKey()));
    }

    @Test
    void wrongMessageOrderIsRejected() {
        // RSA istemcisi PUBLIC beklerken DATA gelirse kanal ProtocolException atar.
        MemoryChannel[] channels = MemoryChannel.pair(
            message -> new Message(Step.DATA, message.payload()), UnaryOperator.identity());
        serverThreads.submit(() -> KeyExchange.forMethod(Method.RSA_2048).establishServer(channels[0]));
        assertThrows(java.net.ProtocolException.class,
            () -> KeyExchange.forMethod(Method.RSA_2048).establishClient(channels[1]));
    }
}
