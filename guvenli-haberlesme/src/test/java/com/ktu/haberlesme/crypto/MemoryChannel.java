package com.ktu.haberlesme.crypto;

import java.io.IOException;
import java.net.ProtocolException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

import com.ktu.haberlesme.crypto.KeyExchange.Channel;
import com.ktu.haberlesme.crypto.KeyExchange.Step;

/** Testlerde iki ucu soket olmadan baglayan bellek ici kanal cifti. */
final class MemoryChannel implements Channel {
    record Message(Step step, byte[] payload) {}

    private static final long TIMEOUT_SECONDS = 10;

    private final BlockingQueue<Message> inbox;
    private final BlockingQueue<Message> outbox;
    private final UnaryOperator<Message> onSend;

    private MemoryChannel(BlockingQueue<Message> inbox, BlockingQueue<Message> outbox,
            UnaryOperator<Message> onSend) {
        this.inbox = inbox;
        this.outbox = outbox;
        this.onSend = onSend;
    }

    /** [0] sunucu, [1] istemci. */
    static MemoryChannel[] pair() {
        return pair(UnaryOperator.identity(), UnaryOperator.identity());
    }

    /**
     * Araya giren saldirgani taklit eder: serverToClient ve clientToServer,
     * ilgili yondeki mesaji degistirebilir.
     */
    static MemoryChannel[] pair(UnaryOperator<Message> serverToClient,
            UnaryOperator<Message> clientToServer) {
        BlockingQueue<Message> toServer = new LinkedBlockingQueue<>();
        BlockingQueue<Message> toClient = new LinkedBlockingQueue<>();
        return new MemoryChannel[] {
            new MemoryChannel(toServer, toClient, serverToClient),
            new MemoryChannel(toClient, toServer, clientToServer)
        };
    }

    @Override
    public void send(Step step, byte[] payload) {
        outbox.add(onSend.apply(new Message(step, payload.clone())));
    }

    @Override
    public byte[] receive(Step expected) throws IOException {
        Message message;
        try {
            message = inbox.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
        if (message == null) {
            throw new IOException("Timed out waiting for " + expected);
        }
        if (message.step() != expected) {
            throw new ProtocolException("Expected " + expected + " but got " + message.step());
        }
        return message.payload();
    }

    static Message flipLastByte(Message message) {
        byte[] copy = message.payload().clone();
        copy[copy.length - 1] ^= 0x01;
        return new Message(message.step(), copy);
    }
}
