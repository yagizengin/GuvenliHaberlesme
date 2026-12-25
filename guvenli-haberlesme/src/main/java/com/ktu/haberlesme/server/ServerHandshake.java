package com.ktu.haberlesme.server;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ProtocolException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;

import com.ktu.haberlesme.crypto.KeyExchange;
import com.ktu.haberlesme.crypto.KeyExchangeMetrics.Method;
import com.ktu.haberlesme.crypto.SessionCrypto;
import com.ktu.haberlesme.crypto.SessionCrypto.Role;
import com.ktu.haberlesme.crypto.SessionKeys;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameChannel;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.Transcript;
import com.ktu.haberlesme.util.Logger;

final class ServerHandshake {
    private final DataInputStream reader;
    private final DataOutputStream writer;
    private final int clientPort;
    private final Transcript transcript = new Transcript();

    ServerHandshake(DataInputStream reader, DataOutputStream writer, int clientPort){
        this.reader = reader;
        this.writer = writer;
        this.clientPort = clientPort;
    }

    private Method readMethod() throws IOException{
        Frame start = FrameCodec.read(reader);
        if(start == null || start.type() != MessageType.KEY_START) throw failure("MODE_MISMATCH");
        if(start.payload().length != 1) throw failure("UNSUPPORTED_KEY_METHOD");

        transcript.add(start);
        for(Method method : Method.values()){
            if(start.payload()[0] == method.id()) return method;
        }
        throw failure("UNSUPPORTED_KEY_METHOD");
    }

    SessionCrypto establish(Frame hello, Frame welcome) throws IOException{
        transcript.add(hello);
        transcript.add(welcome);
        Method method = readMethod();
        var channel = new FrameChannel(reader, writer, transcript);
        SessionKeys keys;
        try{
            keys = KeyExchange.forMethod(method).establishServer(channel);
        } catch(GeneralSecurityException | IOException | IllegalArgumentException e){
            Logger.error("Key exchange failed " + method, e);
            throw failure("KEY_EXCHANGE_FAILED");
        }

        boolean confirmed = false;
        try{
            // Iki taraf da KEY_READY oncesindeki ayni ozeti kullanir
            byte[] digest = transcript.digest();
            Frame ready = FrameCodec.read(reader);
            if(ready == null || ready.type() != MessageType.KEY_READY || ready.payload().length != 16
                    || !MessageDigest.isEqual(ready.payload(), SessionCrypto.confirmTag(keys, Role.CLIENT, digest)))
                throw failure("KEY_CONFIRM_FAILED");

            byte[] tag = SessionCrypto.confirmTag(keys, Role.SERVER, digest);
            FrameCodec.write(writer, new Frame(MessageType.KEY_READY, tag));
            confirmed = true;
            Logger.info("Key confirmed method=" + method + " clientPort=" + clientPort
                    + " serverGenerationNanos=" + channel.generationNanos());
            return new SessionCrypto(keys, Role.SERVER);
        } finally{
            if(!confirmed) keys.destroy();
        }
    }

    private ProtocolException failure(String code) throws IOException{
        Logger.warn(code);
        FrameCodec.write(writer, new Frame(MessageType.ERROR, code.getBytes(StandardCharsets.UTF_8)));
        return new ProtocolException(code);
    }
}
