package com.ktu.haberlesme.server;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ProtocolException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.FrameCodec;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.protocol.TextPayload;

public class ClientHandler implements Runnable {
    
    private final Socket client;
    private final ClientRegistry registry;
    
    private DataOutputStream writer;
    private String clientId;

    static final byte serverCapabilities = 0x00;
    private boolean capabilitiesReceived;
    private byte acceptedCapabilities = 0x00;

    public ClientHandler(Socket client, ClientRegistry registry) {
        this.client = client;
        this.registry = registry;
    }
    
    @Override
    public void run() {
        try (Socket socket = client){
            var reader = new DataInputStream(socket.getInputStream());
            writer = new DataOutputStream(socket.getOutputStream());

            if(!registerClient(reader)) return;

            Frame frame;
            while ((frame = FrameCodec.read(reader)) != null) {
                if(frame.type() == MessageType.QUIT && frame.payload().length == 0) break;
                
                if(frame.type() == MessageType.TEXT) handleText(frame);
                else if(frame.type() == MessageType.CAPABILITIES) handleCapabilities(frame);
                else sendUtf8(MessageType.ERROR, "EXPECTED_TEXT");
            }
            
        } catch(IOException e){
            System.err.println("Client connection failed: " + e.getMessage());
        } finally {
            registry.remove(clientId, this);
            System.out.println("Connection closed: " + client.getRemoteSocketAddress());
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
    }

    private synchronized boolean supportsPdf(){
        if(capabilitiesReceived && (acceptedCapabilities & 0x01) == 0x01) return true;
        return false;
    }

    private boolean registerClient(DataInputStream reader) throws IOException {
        Frame hello = FrameCodec.read(reader);

        if(hello == null) return false;
        if(hello.type() != MessageType.HELLO){
            sendUtf8(MessageType.ERROR, "EXPECTED_HELLO");
            return false;
        }

        clientId = new String(hello.payload(), StandardCharsets.UTF_8);

        if(!clientId.matches("[A-Za-z0-9_-]{1,32}")){
            sendUtf8(MessageType.ERROR, "INVALID_CLIENT_ID");
            return false;
        }

        synchronized (this) {
            if(!registry.register(clientId, this)){
                sendUtf8(MessageType.ERROR, "ID_ALREADY_USED");
                return false;
            }

            sendUtf8(MessageType.WELCOME, clientId);
        }

        System.out.println("Registered: " + clientId);
        return true;
    }

    public synchronized void send(Frame frame) throws IOException {
        FrameCodec.write(writer, frame);
    }

    private void sendUtf8(MessageType type, String payload) throws IOException{
        send(new Frame(type, payload.getBytes(StandardCharsets.UTF_8)));
    }

    private void handleText(Frame frame) throws IOException {
        TextPayload incoming;
        try{
            incoming = TextPayload.decode(frame.payload());
        } catch (ProtocolException e) {
            sendUtf8(MessageType.ERROR, "EXPECTED_TEXT");
            return;
        }
        
        ClientHandler recipient = registry.find(incoming.id());
        if(recipient == null || recipient == this) {
            sendUtf8(MessageType.ERROR, "RECIPIENT_NOT_AVAILABLE");
            return;
        }

        System.out.println("[" + clientId + "->" + incoming.id() + "] " + incoming.text());

        var outgoing = new TextPayload(clientId, incoming.text());
        try{
            recipient.send(new Frame(MessageType.FROM, outgoing.encode()));
        } catch (IOException e) {
            sendUtf8(MessageType.ERROR, "FORWARD_FAILED");
        }


    }

}
