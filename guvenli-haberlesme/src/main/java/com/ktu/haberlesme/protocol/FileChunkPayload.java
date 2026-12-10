package com.ktu.haberlesme.protocol;

import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.UUID;

public record FileChunkPayload(UUID transferId, int chunkIndex, byte[] data) {

    public FileChunkPayload {
        Objects.requireNonNull(transferId, "transferId");
        Objects.requireNonNull(chunkIndex, "chunkIndex");
        Objects.requireNonNull(data, "data");
    }   

    public static FileChunkPayload decode(byte[] payload) throws ProtocolException {
        if(payload.length < 21 || payload.length > 65556) throw new ProtocolException("Invalid Payload Size");

        ByteBuffer buffer = ByteBuffer.wrap(payload);

        UUID id = new UUID(buffer.getLong(), buffer.getLong());

        int index = buffer.getInt();
        if(index < 0) throw new ProtocolException("Chunk Index cannot be negative");

        byte[] data = new byte[buffer.remaining()];
        buffer.get(data);

        return new FileChunkPayload(id, index, data);
    }   

    public byte[] encode(){
        if(chunkIndex < 0) throw new IllegalArgumentException("Chunk Index cannot be negative");
        if(data.length < 1 || data.length > 65536) throw new IllegalArgumentException("Invalid Data Size");

        ByteBuffer buffer = ByteBuffer.allocate(16 + Integer.BYTES + data.length);

        buffer.putLong(transferId.getMostSignificantBits());
        buffer.putLong(transferId.getLeastSignificantBits());
        buffer.putInt(chunkIndex);
        buffer.put(data);

        return buffer.array();
    }
}
