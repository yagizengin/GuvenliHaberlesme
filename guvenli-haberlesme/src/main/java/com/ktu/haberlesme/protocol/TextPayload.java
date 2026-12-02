package com.ktu.haberlesme.protocol;

import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

public record TextPayload(String id, String text) {
    public TextPayload {
        if(id == null || !id.matches("[A-Za-z0-9_-]{1,32}")) {
            throw new IllegalArgumentException("Invalid client ID");
        }
        Objects.requireNonNull(text, "text");
    }

    public byte[] encode() {
        byte[] idBytes = id.getBytes(StandardCharsets.US_ASCII);
        byte[] textBytes = text.getBytes(StandardCharsets.UTF_8);

        return ByteBuffer.allocate(1 + idBytes.length + textBytes.length)
                .put((byte) idBytes.length)
                .put(idBytes)
                .put(textBytes)
                .array();
    }

    public static TextPayload decode(byte[] payload) throws ProtocolException {
        if(payload.length < 2) throw new ProtocolException("Missing ID");

        int idLenght = Byte.toUnsignedInt(payload[0]);
        int textStart = 1 + idLenght;
        if(idLenght < 1 || idLenght > 32 || textStart > payload.length)
            throw new ProtocolException("Invalid ID Lenght");

        String id = new String(payload, 1, idLenght, StandardCharsets.US_ASCII);

        try {
            var textBytes = ByteBuffer.wrap(payload, textStart, payload.length - textStart);
            String text = StandardCharsets.UTF_8.newDecoder().decode(textBytes).toString();
            return new TextPayload(id, text);
        } catch (IllegalArgumentException | CharacterCodingException e){
            throw new ProtocolException("Invalid client ID or UTF-8 text");
        }
    }
}
