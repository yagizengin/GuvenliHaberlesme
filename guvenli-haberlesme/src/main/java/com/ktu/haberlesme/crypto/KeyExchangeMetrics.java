package com.ktu.haberlesme.crypto;

import java.util.List;
import java.util.Objects;

public final class KeyExchangeMetrics {
    private static final int SAMPLE_COUNT = 10;
    private static final double NANOS_PER_MILLISECOND = 1_000_000.0;

    private KeyExchangeMetrics() {}

    public enum Method {
        RSA_2048(0x01), DH_2048(0x02), ECDH(0x03), ML_KEM_768(0x04);

        private final byte id;

        Method(int id) {
            this.id = (byte) id;
        }

        /** KEY_START icerigindeki ve HKDF info degerindeki yontem bayti. */
        public byte id() {
            return id;
        }
    }

    /**
     * Sureler System.nanoTime() farkiyla olculur. Iki yonun uygulama baytlari
     * sayilir. FrameCodec kullaniliyorsa v2 cerceve basliklari da eklenir.
     */
    public record Sample(Method method, long generationNanos, long exchangeNanos,
            long applicationBytes) {
        public Sample {
            Objects.requireNonNull(method, "method");
            if (generationNanos < 0 || exchangeNanos < 0 || applicationBytes < 0) {
                throw new IllegalArgumentException("Measurements cannot be negative");
            }
        }
    }

    public record Average(Method method, double generationMillis, double exchangeMillis,
            double applicationBytes) {}

    public static Average averageOfTen(List<Sample> samples) {
        if (samples.size() != SAMPLE_COUNT) {
            throw new IllegalArgumentException("Expected ten measurements");
        }

        // Dort yontemin olcumleri ayri ayri ortalanir.
        Method method = samples.getFirst().method();
        double generationTotal = 0;
        double exchangeTotal = 0;
        double bytesTotal = 0;
        for (Sample sample : samples) {
            if (sample.method() != method) {
                throw new IllegalArgumentException("Measurements must use the same method");
            }
            generationTotal += sample.generationNanos();
            exchangeTotal += sample.exchangeNanos();
            bytesTotal += sample.applicationBytes();
        }

        return new Average(method,
            generationTotal / SAMPLE_COUNT / NANOS_PER_MILLISECOND,
            exchangeTotal / SAMPLE_COUNT / NANOS_PER_MILLISECOND,
            bytesTotal / SAMPLE_COUNT);
    }
}
