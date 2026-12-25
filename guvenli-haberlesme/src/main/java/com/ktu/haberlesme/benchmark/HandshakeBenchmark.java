package com.ktu.haberlesme.benchmark;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ProtocolException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.ktu.haberlesme.client.SecureHandshake;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Average;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Sample;
import com.ktu.haberlesme.crypto.SessionCrypto;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;

/**
 * Dort anahtar yonteminin el sikismasini calisan bir guvenli sunucuya karsi olcer.
 *
 * <p>Her deneme ayri bir baglantidir. Yontem basina once isinma baglantilari
 * acilir, bunlar kaydedilmez. Uretim suresi yalnizca istemciye aittir ve el
 * sikisma suresinin icindedir, ikisi toplanmaz.
 */
public final class HandshakeBenchmark {
    private static final int WARMUP_COUNT = 10;
    private static final int TRIAL_COUNT = 10;
    private static final int TIMEOUT_MILLIS = 10_000;
    private static final int OUTPUT_BUFFER_BYTES = 131_076;

    static final String CSV_HEADER =
        "yontem,deneme,istemci_portu,istemci_uretim_ns,el_sikisma_ns,uygulama_bayt";

    private HandshakeBenchmark() {}

    /** Istemci portu, denemeyi Wireshark kaydindaki baglantiyla eslestirir. */
    record Measurement(int clientPort, Sample sample) {}

    public static void main(String[] args) {
        if (args.length != 3) {
            System.err.println("Usage: HandshakeBenchmark <host> <port> <output.csv>");
            System.exit(2);
        }
        try {
            run(args[0], Integer.parseInt(args[1]), Path.of(args[2]).toAbsolutePath());
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Benchmark failed: " + e);
            System.exit(1);
        }
    }

    private static void run(String host, int port, Path csv) throws IOException {
        // Dosya sorunu olcumden sonra degil, once fark edilsin
        if (Files.exists(csv)) throw new IOException("File already exists: " + csv);
        if (!Files.isDirectory(csv.getParent())) {
            throw new IOException("Folder not found: " + csv.getParent());
        }

        List<String> rows = new ArrayList<>();
        rows.add(CSV_HEADER);
        System.out.printf("%-12s %20s %15s %15s%n",
            "Method", "Client keygen (ms)", "Handshake (ms)", "App bytes");

        for (Method method : Method.values()) {
            for (int i = 0; i < WARMUP_COUNT; i++) measure(host, port, method);

            List<Sample> samples = new ArrayList<>();
            for (int trial = 1; trial <= TRIAL_COUNT; trial++) {
                Measurement measurement = measure(host, port, method);
                samples.add(measurement.sample());
                rows.add(csvRow(trial, measurement));
            }

            Average average = KeyExchangeMetrics.averageOfTen(samples);
            System.out.printf(Locale.ROOT, "%-12s %20.3f %15.3f %15.1f%n", method,
                average.generationMillis(), average.exchangeMillis(), average.applicationBytes());
        }

        Files.write(csv, rows, StandardOpenOption.CREATE_NEW);
        System.out.println("CSV: " + csv);
    }

    /** Yeni bir baglanti acar, el sikismayi olcer ve baglantiyi kapatir. */
    static Measurement measure(String host, int port, Method method) throws IOException {
        try (Socket socket = new Socket()) {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(TIMEOUT_MILLIS);
            socket.connect(new InetSocketAddress(host, port), TIMEOUT_MILLIS);

            CountingInput received = new CountingInput(new BufferedInputStream(socket.getInputStream()));
            DataInputStream in = new DataInputStream(received);
            DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(socket.getOutputStream(), OUTPUT_BUFFER_BYTES));

            // Kimlikte port var, bu yuzden acik baglantilar arasinda tektir
            Frame hello = new Frame(MessageType.HELLO,
                ("olcum-" + socket.getLocalPort()).getBytes(StandardCharsets.UTF_8));
            Frame welcome = register(in, out, hello);
            SecureHandshake handshake = new SecureHandshake(in, out);

            // establish ilk is olarak KEY_START yollar, sunucu onayi dogrulaninca doner
            long bytesBefore = received.count + out.size();
            long start = System.nanoTime();
            SessionCrypto session = handshake.establish(hello, welcome, method);
            long exchangeNanos = System.nanoTime() - start;
            session.close();

            long bytes = received.count + out.size() - bytesBefore;
            return new Measurement(socket.getLocalPort(),
                new Sample(method, handshake.generationNanos(), exchangeNanos, bytes));
        }
    }

    static String csvRow(int trial, Measurement measurement) {
        Sample sample = measurement.sample();
        return sample.method() + "," + trial + "," + measurement.clientPort() + ","
            + sample.generationNanos() + "," + sample.exchangeNanos() + "," + sample.applicationBytes();
    }

    private static Frame register(DataInputStream in, DataOutputStream out, Frame hello)
            throws IOException {
        FrameCodec.write(out, hello);
        Frame reply = FrameCodec.read(in);
        if (reply == null) throw new EOFException("Connection closed during registration");
        if (reply.type() == MessageType.ERROR) {
            throw new ProtocolException(new String(reply.payload(), StandardCharsets.UTF_8));
        }
        if (reply.type() != MessageType.WELCOME) {
            throw new ProtocolException("Unexpected reply: " + reply.type());
        }
        return reply;
    }

    /**
     * Okunan baytlari sayar. SecureHandshake siradaki basliga bakip geri sardigi
     * icin reset sayaci da geri alir, ayni bayt iki kez sayilmaz.
     */
    private static final class CountingInput extends FilterInputStream {
        private long count;
        private long marked;

        CountingInput(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value != -1) count++;
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) count += read;
            return read;
        }

        @Override
        public synchronized void mark(int limit) {
            super.mark(limit);
            marked = count;
        }

        @Override
        public synchronized void reset() throws IOException {
            super.reset();
            count = marked;
        }
    }
}
