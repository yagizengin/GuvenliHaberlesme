package com.ktu.haberlesme.protocol;

import java.net.ProtocolException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class Transcript {
    private final MessageDigest hash;
    private boolean finished;

    public Transcript(){
        try{
            hash = MessageDigest.getInstance("SHA-256");
        } catch(NoSuchAlgorithmException e){
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    public void add(Frame frame) throws ProtocolException{
        if(finished) throw new IllegalStateException("Transcript already finished");
        hash.update(FrameCodec.header(frame.type(), frame.payload().length));
        hash.update(frame.payload());
    }

    public byte[] digest(){
        if(finished) throw new IllegalStateException("Transcript already finished");
        finished = true;
        return hash.digest();
    }
}
