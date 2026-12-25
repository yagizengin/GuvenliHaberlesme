package com.ktu.haberlesme.crypto;

import java.io.IOException;
import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.ktu.haberlesme.aes.AesCbc;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameCodec;

public final class SessionCrypto implements AutoCloseable {
    public enum Role {
        CLIENT(1), SERVER(2);

        private final byte code;

        Role(int code){
            this.code = (byte) code;
        }
    }

    private static final SecureRandom random = new SecureRandom();
    private static final int IV_SIZE = 16;
    private static final int TAG_SIZE = 32;
    private static final int OVERHEAD = Long.BYTES + IV_SIZE + TAG_SIZE;
    public static final int MAX_PLAINTEXT = (FrameCodec.MAX_PAYLOAD - OVERHEAD) / 16 * 16 - 1;

    private final SessionKeys keys;
    private final Role sender;
    private final Role receiver;
    private long sendIndex;
    private long receiveIndex;

    public SessionCrypto(SessionKeys keys, Role role){
        this.keys = keys;
        sender = role;
        receiver = role == Role.SERVER ? Role.CLIENT : Role.SERVER;
    }

    private static Mac hmac(byte[] key) throws IOException{
        try{
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac;
        } catch(GeneralSecurityException e){
            throw new IOException("Cannot initialize HMAC", e);
        } finally{
            Arrays.fill(key, (byte) 0);
        }
    }

    public static byte[] confirmTag(SessionKeys keys, Role role, byte[] digest) throws IOException{
        Mac mac = hmac(keys.confirmKey());
        mac.update(role.code);
        return Arrays.copyOf(mac.doFinal(digest), 16);
    }

    private byte[] tag(Frame frame, Role direction) throws IOException{
        byte[] payload = frame.payload();
        Mac mac = hmac(keys.recordHmacKey());
        mac.update(FrameCodec.header(frame.type(), payload.length));
        mac.update(direction.code);
        mac.update(payload, 0, payload.length - TAG_SIZE);
        return mac.doFinal();
    }

    public synchronized Frame protect(Frame frame) throws IOException{
        if(frame.payload().length > MAX_PLAINTEXT) throw new ProtocolException("Frame is too large");
        if(sendIndex == Long.MAX_VALUE) throw new ProtocolException("Sequence exhausted");

        byte[] iv = new byte[IV_SIZE];
        random.nextBytes(iv);
        byte[] key = keys.aesKey();
        try{
            byte[] encrypted = AesCbc.encryptCbc(key, iv, frame.payload());
            var buffer = ByteBuffer.allocate(OVERHEAD + encrypted.length);
            buffer.putLong(sendIndex).put(iv).put(encrypted);

            Frame outgoing = new Frame(frame.type(), buffer.array());
            buffer.put(tag(outgoing, sender));
            sendIndex++;
            return outgoing;
        } finally{
            Arrays.fill(key, (byte) 0);
        }
    }

    public synchronized Frame unprotect(Frame frame) throws IOException{
        byte[] payload = frame.payload();
        int size = payload.length - OVERHEAD;
        if(size < 16 || size % 16 != 0 || payload.length > FrameCodec.MAX_PAYLOAD)
            throw new ProtocolException("INVALID_SECURE_RECORD");

        // Etiket ve sira dogrulanmadan sifreyi acma
        byte[] received = Arrays.copyOfRange(payload, payload.length - TAG_SIZE, payload.length);
        var buffer = ByteBuffer.wrap(payload);
        if(!MessageDigest.isEqual(tag(frame, receiver), received)
                || buffer.getLong() != receiveIndex || receiveIndex == Long.MAX_VALUE)
            throw new ProtocolException("INVALID_SECURE_RECORD");

        byte[] iv = new byte[IV_SIZE];
        byte[] encrypted = new byte[size];
        buffer.get(iv).get(encrypted);

        byte[] key = keys.aesKey();
        try{
            byte[] data = AesCbc.decryptCbc(key, iv, encrypted);
            receiveIndex++;
            return new Frame(frame.type(), data);
        } catch(IllegalArgumentException e){
            throw new ProtocolException("INVALID_SECURE_RECORD");
        } finally{
            Arrays.fill(key, (byte) 0);
        }
    }

    @Override
    public synchronized void close(){
        keys.destroy();
    }
}
