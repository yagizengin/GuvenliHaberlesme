package com.ktu.haberlesme.protocol;

import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.UUID;

public record SecureTextPayload(UUID messageId, TextPayload message) {
    public byte[] encode(){
        byte[] data = message.encode();
        return ByteBuffer.allocate(16 + data.length)
            .putLong(messageId.getMostSignificantBits())
            .putLong(messageId.getLeastSignificantBits())
            .put(data).array();
    }

    public static SecureTextPayload decode(byte[] payload) throws ProtocolException{
        if(payload.length < 18) throw new ProtocolException("Missing message ID or text payload");
        var buffer = ByteBuffer.wrap(payload);
        UUID id = new UUID(buffer.getLong(), buffer.getLong());
        return new SecureTextPayload(id, TextPayload.decode(Arrays.copyOfRange(payload, 16, payload.length)));
    }
}
