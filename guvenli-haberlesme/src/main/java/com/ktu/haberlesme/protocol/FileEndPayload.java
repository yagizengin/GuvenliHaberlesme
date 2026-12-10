package com.ktu.haberlesme.protocol;

import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.UUID;

public record FileEndPayload(UUID transferId) {
    
    public FileEndPayload{
        Objects.requireNonNull(transferId);
    }

    public static FileEndPayload decode(byte[] payload) throws ProtocolException {
        if(payload.length != 16) throw new ProtocolException("Invalid payload size");

        ByteBuffer buffer = ByteBuffer.wrap(payload);
        UUID id = new UUID(buffer.getLong(),buffer.getLong());

        return new FileEndPayload(id);
    }

    public byte[] encode(){
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putLong(transferId.getMostSignificantBits());
        buffer.putLong(transferId.getLeastSignificantBits());

        return buffer.array();
    }
}
