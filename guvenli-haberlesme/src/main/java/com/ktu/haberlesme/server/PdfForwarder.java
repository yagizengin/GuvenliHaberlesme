package com.ktu.haberlesme.server;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import com.ktu.haberlesme.protocol.DeliveryPayload;
import com.ktu.haberlesme.protocol.FileChunkPayload;
import com.ktu.haberlesme.protocol.FileEndPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.util.Logger;

public class PdfForwarder {
    private final ClientHandler recipient;
    private static final int CHUNK_SIZE = 65536;

    public PdfForwarder(ClientHandler recipient){
        this.recipient = recipient;
    }

    synchronized void forward(Path path, FileStartPayload metadata, String senderId) throws IOException{
        sendFile(path, metadata, senderId);
        sendFrame(endFrame(metadata.transferId()));
    }

    synchronized void forwardSecure(Path path, FileStartPayload metadata, ClientHandler sender,
                                    DeliveryTracker deliveries) throws IOException{
        UUID id = UUID.randomUUID();
        var original = new DeliveryPayload(DeliveryPayload.Kind.PDF, metadata.transferId());
        var outgoing = new FileStartPayload(id, sender.getClientId(), metadata.fileName(),
                metadata.fileSize(), metadata.sha256());

        sendFile(path, outgoing, sender.getClientId());
        try{
            deliveries.sendLast(sender, recipient, original, id, endFrame(id));
        } catch(IOException e){
            throw new ForwardException("Could not forward FILE_END", e);
        }
    }

    private void sendFile(Path path, FileStartPayload metadata, String senderId) throws IOException{
        boolean started = false;
        try(InputStream input = Files.newInputStream(path)){
            sendStart(metadata, senderId);
            started = true;
            sendChunks(input, metadata.transferId(), metadata.fileSize());
        } catch(IOException e){
            // FILE_START sonrasi okuma yarida kalirsa alici eksik dosyayi temizlesin
            if(started) recipient.disconnect();
            throw e;
        }
    }

    private void sendFrame(Frame frame) throws ForwardException {
        try {
            recipient.send(frame);
        } catch (IOException e) {
            throw new ForwardException("Could not forward " + frame.type(), e);
        }
    }

    private void sendStart(FileStartPayload metadata, String senderId) throws ForwardException {
        FileStartPayload outgoing = new FileStartPayload(
            metadata.transferId(), senderId, metadata.fileName(), metadata.fileSize(), metadata.sha256());

        sendFrame(new Frame(MessageType.FILE_START, outgoing.encode()));
    }

    private void sendChunks(InputStream input, UUID transferId, long fileSize) throws IOException{
        int chunkIndex = 0;
        long bytesSent = 0;
        byte[] data;

        while((data = input.readNBytes(CHUNK_SIZE)).length > 0){
            if(data.length > fileSize - bytesSent)
                throw new IOException("Chunk exceeds the declared file size");

            FileChunkPayload outgoing = new FileChunkPayload(transferId, chunkIndex, data);
            sendFrame(new Frame(MessageType.FILE_CHUNK, outgoing.encode()));

            chunkIndex++;
            bytesSent += data.length;
            Logger.trace("Forwarded " + transferId + " " + bytesSent + "/" + fileSize);
        }

        if(bytesSent != fileSize)
            throw new IOException("File size does not match");
    }

    private Frame endFrame(UUID transferId){
        return new Frame(MessageType.FILE_END, new FileEndPayload(transferId).encode());
    }

}
