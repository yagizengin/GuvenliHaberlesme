package com.ktu.haberlesme.protocol;

import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.util.UUID;

public record DeliveryPayload(Kind kind, UUID id) {
    public enum Kind {
        TEXT(1), PDF(2);

        private final byte code;

        Kind(int code){
            this.code = (byte) code;
        }
    }

    public byte[] encode(){
        return ByteBuffer.allocate(17).put(kind.code)
            .putLong(id.getMostSignificantBits())
            .putLong(id.getLeastSignificantBits()).array();
    }

    public static DeliveryPayload decode(byte[] payload) throws ProtocolException{
        if(payload.length != 17) throw new ProtocolException("Invalid delivery length");
        var buffer = ByteBuffer.wrap(payload);
        Kind kind = switch(buffer.get()){
            case 1 -> Kind.TEXT;
            case 2 -> Kind.PDF;
            default -> throw new ProtocolException("Invalid delivery type");
        };
        return new DeliveryPayload(kind, new UUID(buffer.getLong(), buffer.getLong()));
    }
}
