package com.ktu.haberlesme.protocol;

import java.net.ProtocolException;

public enum MessageType {
    HELLO(1), WELCOME(2), TEXT(3), FROM(4), ERROR(5), QUIT(6), FILE_START(7), FILE_CHUNK(8), FILE_END(9), CAPABILITIES(10), KEY_START(11), KEY_PUBLIC(12), KEY_DATA(13), KEY_READY(14), DELIVERED(15);

    private final int code;

    MessageType(int code){
        this.code = code;
    }

    public int getCode(){
        return code;
    }

    public static MessageType fromCode(int code) throws ProtocolException{
        for (MessageType type : values()) {
            if(type.code == code) return type;
        }
        throw new ProtocolException("Unknown message type " + code);
    }
}
