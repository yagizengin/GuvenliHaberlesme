package com.ktu.haberlesme.protocol;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ProtocolException;
import java.nio.ByteBuffer;

public final class FrameCodec {
    private static final int VERSION = 2;
    private static final int HEADER_BYTES = 2;
    private static final int MAX_LENGTH = 128 * 1024;

    public static final int MAX_PAYLOAD = MAX_LENGTH - HEADER_BYTES;

    private FrameCodec() {}

    public static byte[] header(MessageType type, int payloadLength) throws ProtocolException{
        if(payloadLength < 0 || payloadLength > MAX_PAYLOAD) throw new ProtocolException("Frame is too large");

        // PROTOCOL.md'de belirtilen sekilde
        return ByteBuffer.allocate(6)
            .putInt(HEADER_BYTES + payloadLength) // Length (4 bytes)
            .put((byte) VERSION) // Version (1 byte)
            .put((byte) type.getCode()) // Type (1 byte)
            .array();
    }

    public static void write(DataOutputStream out, Frame frame) throws IOException {
        byte[] payload = frame.payload();
        out.write(header(frame.type(), payload.length));
        out.write(payload); // Payload
        out.flush();
    }

    public static Frame read(DataInputStream in) throws IOException{
        int firstByte = in.read();
        if(firstByte == -1) return null;

        // 4 bayttan integeri yarat
        int length = (firstByte << 24) | (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();

        if(length < HEADER_BYTES || length > MAX_LENGTH) throw new ProtocolException("Invalid frame length: " + length);

        int version = in.readUnsignedByte();
        if(version != VERSION) throw new ProtocolException("Unsupported protocol version " + version);

        MessageType type = MessageType.fromCode(in.readUnsignedByte());
        byte[] payload = new byte[length - HEADER_BYTES];
        in.readFully(payload);
        return new Frame(type, payload);
    }
}
