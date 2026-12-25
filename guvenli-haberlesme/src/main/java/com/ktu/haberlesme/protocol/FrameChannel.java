package com.ktu.haberlesme.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.ProtocolException;
import java.nio.charset.StandardCharsets;

import com.ktu.haberlesme.crypto.KeyExchange;

public final class FrameChannel implements KeyExchange.Channel {
    private final DataInputStream in;
    private final DataOutputStream out;
    private final Transcript transcript;
    private long generationNanos = -1;

    public FrameChannel(DataInputStream in, DataOutputStream out, Transcript transcript){
        this.in = in;
        this.out = out;
        this.transcript = transcript;
    }

    private static MessageType toMessageType(KeyExchange.Step step){
        return switch(step){
            case PUBLIC -> MessageType.KEY_PUBLIC;
            case DATA -> MessageType.KEY_DATA;
        };
    }

    private static void checkPayload(Frame frame) throws ProtocolException{
        int length = frame.payload().length;
        if(frame.type() == MessageType.KEY_PUBLIC && (length == 0 || length > 4096))
            throw new ProtocolException("Invalid public key length");
        if(frame.type() == MessageType.KEY_DATA && length != 256 && length != 1088)
            throw new ProtocolException("Invalid key data length");
    }

    @Override
    public void keyGenerated(long nanos){
        generationNanos = nanos;
    }

    public long generationNanos(){
        return generationNanos;
    }

    @Override
    public void send(KeyExchange.Step step, byte[] payload) throws IOException{
        Frame frame = new Frame(toMessageType(step), payload);
        checkPayload(frame);
        FrameCodec.write(out, frame);
        transcript.add(frame);
    }

    @Override
    public byte[] receive(KeyExchange.Step expected) throws IOException{
        Frame frame = FrameCodec.read(in);
        if(frame == null) throw new EOFException("Connection closed during key exchange");
        if(frame.type() == MessageType.ERROR)
            throw new ProtocolException(new String(frame.payload(), StandardCharsets.UTF_8));
        if(frame.type() != toMessageType(expected)) throw new ProtocolException("Unexpected key frame");
        checkPayload(frame);
        transcript.add(frame);
        return frame.payload();
    }
}
