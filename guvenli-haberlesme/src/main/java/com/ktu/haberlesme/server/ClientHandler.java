package com.ktu.haberlesme.server;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ProtocolException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.ktu.haberlesme.crypto.SessionCrypto;
import com.ktu.haberlesme.protocol.DeliveryPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.SecureTextPayload;
import com.ktu.haberlesme.protocol.TextPayload;
import com.ktu.haberlesme.util.Logger;

public class ClientHandler implements Runnable {
    private final Socket client;
    private final ClientRegistry registry;
    private final PdfForwarder pdfForwarder;
    private final boolean secure;
    private final long deadline;
    private final AtomicBoolean registering = new AtomicBoolean(true);

    private DataOutputStream writer;
    private String clientId;
    private SessionCrypto session;

    static final byte serverCapabilities = 0x01;
    private boolean capabilitiesReceived;
    private byte acceptedCapabilities = 0x00;
    private PdfTransferHandler pdfHandler;

    public ClientHandler(Socket client, ClientRegistry registry){
        this(client, registry, false);
    }

    public ClientHandler(Socket client, ClientRegistry registry, boolean secure){
        this(client, registry, secure, 10000);
    }

    ClientHandler(Socket client, ClientRegistry registry, boolean secure, long timeoutMillis){
        this.deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        this.client = client;
        this.registry = registry;
        this.secure = secure;
        this.pdfForwarder = new PdfForwarder(this);
    }

    @Override
    public void run(){
        Thread timer = Thread.startVirtualThread(this::watchRegistration);
        try(Socket socket = client){
            socket.setTcpNoDelay(true);
            var reader = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            writer = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 131076));

            if(!registerClient(reader)) return;
            timer.interrupt();
            pdfHandler = new PdfTransferHandler(this, registry);
            readFrames(reader);
        } catch(IOException e){
            Logger.error("Connection failed " + client.getRemoteSocketAddress(), e);
        } finally{
            timer.interrupt();
            registry.remove(clientId, this);
            synchronized(this){
                if(session != null) session.close();
            }
            if(pdfHandler != null) pdfHandler.close();
            registry.deliveries.disconnect(this);
            Logger.info("Connection closed " + client.getRemoteSocketAddress());
        }
    }

    private void watchRegistration(){
        try{
            TimeUnit.NANOSECONDS.sleep(deadline - System.nanoTime());
            if(registering.compareAndSet(true, false)){
                Logger.warn("Registration timed out " + client.getRemoteSocketAddress());
                disconnect();
            }
        } catch(InterruptedException e){
            Thread.currentThread().interrupt();
        }
    }

    private boolean registerClient(DataInputStream reader) throws IOException{
        Frame hello = FrameCodec.read(reader);
        if(hello == null) return false;
        if(hello.type() != MessageType.HELLO){
            sendUtf8(MessageType.ERROR, "EXPECTED_HELLO");
            return false;
        }

        String id = new String(hello.payload(), StandardCharsets.UTF_8);
        if(!id.matches("[A-Za-z0-9_-]{1,32}")){
            sendUtf8(MessageType.ERROR, "INVALID_CLIENT_ID");
            return false;
        }

        clientId = id;
        if(!registry.reserve(clientId, this)){
            sendUtf8(MessageType.ERROR, "ID_ALREADY_USED");
            return false;
        }

        Frame welcome = new Frame(MessageType.WELCOME, hello.payload());
        FrameCodec.write(writer, welcome);
        if(secure) session = new ServerHandshake(reader, writer, client.getPort()).establish(hello, welcome);

        if(System.nanoTime() - deadline >= 0 || !registering.compareAndSet(true, false)) return false;
        if(!registry.register(clientId, this)) return false;
        Logger.info("Registered " + clientId);
        return true;
    }

    private void readFrames(DataInputStream reader) throws IOException{
        Frame frame;
        while((frame = FrameCodec.read(reader)) != null){
            if(secure){
                try{
                    frame = session.unprotect(frame);
                } catch(ProtocolException e){
                    sendUtf8(MessageType.ERROR, "INVALID_SECURE_RECORD");
                    return;
                }
            }

            switch(frame.type()){ // switchin boyle kullanilabildigini yeni ogrendim cok iyiymis
                case TEXT -> handleText(frame);
                case CAPABILITIES -> handleCapabilities(frame);
                case FILE_START -> pdfHandler.handleStart(frame);
                case FILE_CHUNK -> pdfHandler.handleChunk(frame);
                case FILE_END -> pdfHandler.handleEnd(frame);
                case DELIVERED -> handleDelivery(frame);
                case KEY_START, KEY_PUBLIC, KEY_DATA, KEY_READY -> {
                    sendUtf8(MessageType.ERROR, secure ? "KEY_EXCHANGE_FAILED" : "MODE_MISMATCH");
                    return;
                }
                case QUIT -> {
                    if(frame.payload().length == 0){
                        Logger.info("QUIT " + clientId);
                        return;
                    }
                    sendUtf8(MessageType.ERROR, "EXPECTED_TEXT");
                }
                default -> sendUtf8(MessageType.ERROR, "EXPECTED_TEXT");
            }
        }
    }

    private synchronized void handleCapabilities(Frame frame) throws IOException{
        if(capabilitiesReceived || frame.payload().length != 1){
            sendUtf8(MessageType.ERROR, "INVALID_CAPABILITIES");
            return;
        }
        acceptedCapabilities = (byte) (serverCapabilities & frame.payload()[0]);
        send(new Frame(MessageType.CAPABILITIES, new byte[] {acceptedCapabilities}));
        capabilitiesReceived = true;
        Logger.info(clientId + " capabilities " + acceptedCapabilities);
    }

    synchronized boolean supportsPdf(){
        return capabilitiesReceived && (acceptedCapabilities & 0x01) != 0;
    }

    String getClientId(){
        return clientId;
    }

    boolean isSecure(){
        return secure;
    }

    void forwardPdf(Path path, FileStartPayload metadata, ClientHandler sender) throws IOException{
        if(secure) pdfForwarder.forwardSecure(path, metadata, sender, registry.deliveries);
        else pdfForwarder.forward(path, metadata, sender.getClientId());
    }

    // Sira numarasi ve sokete yazma ayni kilidin icinde olmali
    public synchronized void send(Frame frame) throws IOException{
        if(isClosed()) throw new IOException("Connection closed");
        try{
            if(session != null) frame = session.protect(frame);
            FrameCodec.write(writer, frame);
        } catch(IOException e){
            disconnect();
            throw e;
        }
    }

    void sendUtf8(MessageType type, String payload) throws IOException{
        if(type == MessageType.ERROR) Logger.warn("Sending " + payload + " to " + client.getRemoteSocketAddress());
        send(new Frame(type, payload.getBytes(StandardCharsets.UTF_8)));
    }

    void sendDeliveryError(String code, DeliveryPayload original) throws IOException{
        if(secure && original != null) code += "|" + original.kind() + "|" + original.id();
        sendUtf8(MessageType.ERROR, code);
    }

    private void handleDelivery(Frame frame) throws IOException{
        if(!secure){
            sendUtf8(MessageType.ERROR, "EXPECTED_TEXT");
            return;
        }
        try{
            registry.deliveries.confirm(this, DeliveryPayload.decode(frame.payload()));
        } catch(ProtocolException e){
            sendUtf8(MessageType.ERROR, "INVALID_DELIVERY_ACK");
        }
    }

    private void handleText(Frame frame) throws IOException{
        TextPayload incoming;
        DeliveryPayload original = null;
        try{
            if(secure){
                var text = SecureTextPayload.decode(frame.payload());
                incoming = text.message();
                original = new DeliveryPayload(DeliveryPayload.Kind.TEXT, text.messageId());
            } else {
                incoming = TextPayload.decode(frame.payload());
            }
        } catch(ProtocolException e){
            sendUtf8(MessageType.ERROR, "EXPECTED_TEXT");
            return;
        }

        if(secure && registry.deliveries.contains(this, original)){
            sendDeliveryError("DELIVERY_ID_IN_USE", original);
            return;
        }

        ClientHandler recipient = registry.find(incoming.id());
        if(recipient == null || recipient == this || recipient.isClosed() || recipient.isSecure() != secure){
            sendDeliveryError("RECIPIENT_NOT_AVAILABLE", original);
            return;
        }

        Logger.info("Text " + clientId + " -> " + incoming.id());
        Logger.displayText(clientId, incoming.id(), incoming.text());

        var outgoing = new TextPayload(clientId, incoming.text());
        UUID id = secure ? UUID.randomUUID() : null;
        byte[] data = secure ? new SecureTextPayload(id, outgoing).encode() : outgoing.encode();
        if(data.length > (secure ? SessionCrypto.MAX_PLAINTEXT : FrameCodec.MAX_PAYLOAD)){
            sendDeliveryError("FORWARD_FAILED", original);
            return;
        }

        try{
            Frame from = new Frame(MessageType.FROM, data);
            if(secure) registry.deliveries.sendLast(this, recipient, original, id, from);
            else recipient.send(from);
            Logger.trace("Forwarded text to " + incoming.id());
        } catch(IOException e){
            Logger.error("Could not forward text to " + incoming.id(), e);
            sendDeliveryError("FORWARD_FAILED", original);
        }
    }

    void disconnect(){
        try{
            client.close();
        } catch(IOException e){
            Logger.error("Cannot close socket", e);
        }
    }

    boolean isClosed(){
        return client.isClosed();
    }
}
