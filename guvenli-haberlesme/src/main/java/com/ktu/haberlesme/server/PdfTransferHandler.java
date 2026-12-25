package com.ktu.haberlesme.server;

import java.io.IOException;
import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.ktu.haberlesme.protocol.DeliveryPayload;
import com.ktu.haberlesme.protocol.FileChunkPayload;
import com.ktu.haberlesme.protocol.FileEndPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.transfer.PdfReceiver;
import com.ktu.haberlesme.util.Logger;

public class PdfTransferHandler {
    private final ClientHandler sender;
    private final ClientRegistry registry;
    private final long idleTimeoutNanos;
    private long lastProgress;
    private ClientHandler recipient;
    private FileStartPayload metadata;
    private PdfReceiver receiver;
    private UUID rejectedTransferId;

    public PdfTransferHandler(ClientHandler sender, ClientRegistry registry){
        this(sender, registry, Long.getLong("pdf.idleTimeoutMillis", 120000L));
    }

    PdfTransferHandler(ClientHandler sender, ClientRegistry registry, long idleTimeoutMillis){
        this.sender = sender;
        this.registry = registry;
        this.idleTimeoutNanos = TimeUnit.MILLISECONDS.toNanos(idleTimeoutMillis);
    }

    synchronized void handleStart(Frame frame) throws IOException{
        rejectedTransferId = null;

        FileStartPayload incoming;
        try{
            incoming = FileStartPayload.decode(frame.payload());
        } catch (ProtocolException e){
            rejectTransfer(transferIdPrefix(frame), "INVALID_FILE_TRANSFER");
            return;
        }

        if(!sender.supportsPdf() || receiver != null){
            rejectTransfer(incoming.transferId(), "INVALID_FILE_TRANSFER");
            return;
        }

        if(sender.isSecure() && registry.deliveries.contains(sender, delivery(incoming.transferId()))){
            rejectTransfer(incoming.transferId(), "DELIVERY_ID_IN_USE");
            return;
        }

        ClientHandler target = registry.find(incoming.peerId());

        if(target == null || target == sender || target.isClosed() || target.isSecure() != sender.isSecure()){
            rejectTransfer(incoming.transferId(), "RECIPIENT_NOT_AVAILABLE");
            return;
        }

        if(!target.supportsPdf()){
            rejectTransfer(incoming.transferId(), "RECIPIENT_FILE_NOT_SUPPORTED");
            return;
        }

        try {
            receiver = new PdfReceiver(incoming);
        } catch (IOException e) {
            Logger.error("Could not create temporary PDF " + incoming.transferId(), e);
            rejectTransfer(incoming.transferId(), "FILE_TRANSFER_FAILED");
            return;
        }
        metadata = incoming;
        recipient = target;
        Logger.info("Receiving PDF " + incoming.transferId() + " " + sender.getClientId()
                + " -> " + incoming.peerId() + " (" + incoming.fileSize() + " bytes)");
        lastProgress = System.nanoTime();
        if(idleTimeoutNanos > 0){
            PdfReceiver current = receiver;
            Thread.startVirtualThread(() -> watchUpload(current));
        }
    }

    private synchronized void watchUpload(PdfReceiver current){
        try {
            while(receiver == current){
                long remaining = idleTimeoutNanos - (System.nanoTime() - lastProgress);
                if(remaining <= 0){
                    Logger.warn("PDF upload timed out " + metadata.transferId());
                    rejectTransfer(metadata.transferId(), "INVALID_FILE_TRANSFER");
                    return;
                }
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
        } catch (InterruptedException e){
            Logger.trace("PDF timer interrupted");
            Thread.currentThread().interrupt();
        } catch (IOException e){
            Logger.error("PDF timeout response failed", e);
        }
    }

    private static UUID transferIdPrefix(Frame frame){
        if(frame.payload().length < 16) return null;
        ByteBuffer buffer = ByteBuffer.wrap(frame.payload());
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private DeliveryPayload delivery(UUID id){
        return id == null ? null : new DeliveryPayload(DeliveryPayload.Kind.PDF, id);
    }

    private void rejectTransfer(UUID transferId, String errorCode) throws IOException{
        Logger.warn("Rejected PDF " + transferId + " " + errorCode);
        if(metadata != null && metadata.transferId().equals(transferId)) resetTransfer();
        rejectedTransferId = transferId;
        sender.sendDeliveryError(errorCode, delivery(transferId));
    }

    synchronized void handleChunk(Frame frame) throws IOException{
        if(rejectedTransferId != null && rejectedTransferId.equals(transferIdPrefix(frame))) return;

        FileChunkPayload incoming;
        try {
            incoming = FileChunkPayload.decode(frame.payload());
        } catch (ProtocolException e) {
            if(receiver == null){
                sender.sendUtf8(MessageType.ERROR, "INVALID_FILE_TRANSFER");
                return;
            }
            rejectTransfer(metadata.transferId(), "INVALID_FILE_TRANSFER");
            return;
        }

        if(receiver == null){
            rejectTransfer(incoming.transferId(), "INVALID_FILE_TRANSFER");
            return;
        }
        try {
            receiver.append(incoming);
            lastProgress = System.nanoTime();
            Logger.trace("Received " + incoming.transferId() + " chunk " + incoming.chunkIndex());
        } catch (ProtocolException e) {
            Logger.warn("Invalid chunk for " + metadata.transferId() + " " + e.getMessage());
            rejectTransfer(metadata.transferId(), "INVALID_FILE_TRANSFER");
        } catch (IOException e){
            Logger.error("Could not write PDF " + metadata.transferId(), e);
            rejectTransfer(metadata.transferId(), "FILE_TRANSFER_FAILED");
        }
    }

    synchronized void close(){
        if(metadata != null) Logger.warn("Incomplete PDF " + metadata.transferId());
        resetTransfer();
        rejectedTransferId = null;
    }

    private void resetTransfer(){
        try{
            if(receiver != null) receiver.close();
        } catch(IOException e){
            Logger.error("Could not delete temporary PDF", e);
        } finally{
            receiver = null;
            metadata = null;
            recipient = null;
            notifyAll();
        }
    }

    synchronized void handleEnd(Frame frame) throws IOException{
        if(rejectedTransferId != null && rejectedTransferId.equals(transferIdPrefix(frame))){
            rejectedTransferId = null;
            return;
        }

        FileEndPayload incoming;
        try {
            incoming = FileEndPayload.decode(frame.payload());
        } catch (ProtocolException e) {
            UUID id = metadata == null ? transferIdPrefix(frame) : metadata.transferId();
            if(receiver != null) resetTransfer();
            sender.sendDeliveryError("INVALID_FILE_TRANSFER", delivery(id));
            return;
        }

        if(receiver == null){
            sender.sendDeliveryError("INVALID_FILE_TRANSFER", delivery(incoming.transferId()));
            return;
        }

        var original = delivery(metadata.transferId());
        String errorCode;
        try {
            Path path = receiver.finish(incoming);
            Logger.info("Verified PDF " + metadata.transferId());
            if(sender.isSecure()) savePdf(path);

            if(registry.find(metadata.peerId()) != recipient || recipient.isClosed()){
                errorCode = "RECIPIENT_NOT_AVAILABLE";
            } else if(!recipient.supportsPdf()){
                errorCode = "RECIPIENT_FILE_NOT_SUPPORTED";
            } else {
                Logger.info("Forwarding PDF " + metadata.transferId());
                recipient.forwardPdf(path, metadata, sender);
                Logger.info("Forwarded PDF " + metadata.transferId());
                return;
            }
        } catch (ProtocolException e) {
            Logger.warn("Invalid PDF " + metadata.transferId() + " " + e.getMessage());
            errorCode = "INVALID_FILE_TRANSFER";
        } catch (ForwardException e) {
            Logger.error("PDF " + metadata.transferId() + " " + e.getMessage(), e.getCause());
            errorCode = "FORWARD_FAILED";
        } catch (IOException e) {
            Logger.error("PDF file operation failed " + metadata.transferId(), e);
            errorCode = "FILE_TRANSFER_FAILED";
        } finally {
            resetTransfer();
        }
        sender.sendDeliveryError(errorCode, original);
    }

    private void savePdf(Path source) throws IOException{
        Path directory = Path.of(System.getProperty("pdf.directory",
                Path.of(System.getProperty("user.home"), ".guvenli-haberlesme", "received").toString()));
        Files.createDirectories(directory);

        // Istemcinin gonderdigi dosya adini disk yolu olarak kullanma
        Path file = Files.createTempFile(directory, metadata.transferId() + "-", ".pdf");
        try(var out = Files.newOutputStream(file)){
            Files.copy(source, out);
        } catch(IOException e){
            Files.deleteIfExists(file);
            throw e;
        }
        Logger.info("Saved PDF " + file.getFileName());
    }
}
