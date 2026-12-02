package com.ktu.haberlesme.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ProtocolException;

public final class FrameCodec {
    private static final int VERSION = 2;
    private static final int HEADER_BYTES = 2;
    private static final int MAX_LENGTH = 128 * 1024;

    private FrameCodec() {}

    public static void write(DataOutputStream out, Frame frame) throws IOException {
        byte[] payload = frame.payload();
        if(payload.length > MAX_LENGTH - HEADER_BYTES) throw new ProtocolException("Frame is too large");

        // this is declared in the PROTOCOL.md 
        out.writeInt(HEADER_BYTES + payload.length); // Length (4 bytes)
        out.writeByte(VERSION); // Version (1 byte)
        out.writeByte(frame.type().getCode()); // Type (1 byte)
        out.write(payload); // Payload
        out.flush();
    }

    public static Frame read(DataInputStream in) throws IOException{
        int firstByte = in.read();
        if(firstByte == -1) return null;

        // reconstruct the length from first 4 bytes
        int length = (firstByte << 24) | (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();

        if(length < HEADER_BYTES || length > MAX_LENGTH) throw new ProtocolException("Invalid frame lenght" + length);

        int version = in.readUnsignedByte();
        if(version != VERSION) throw new ProtocolException("Unsupported protocol version " + version);

        MessageType type = MessageType.fromCode(in.readUnsignedByte());
        byte[] payload = new byte[length - HEADER_BYTES];
        in.readFully(payload);
        return new Frame(type, payload);
    }
}
