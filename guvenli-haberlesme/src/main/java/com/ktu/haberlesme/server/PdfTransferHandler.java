package com.ktu.haberlesme.server;

import java.io.IOException;
import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.ktu.haberlesme.protocol.FileChunkPayload;
import com.ktu.haberlesme.protocol.FileEndPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.protocol.Frame;
import com.ktu.haberlesme.protocol.MessageType;
import com.ktu.haberlesme.transfer.PdfReceiver;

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

        ClientHandler target = registry.find(incoming.peerId());

        if(target == null || target == sender || target.isClosed()){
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
            //TODO: LOGGER Geçici PDF oluşturulamadı
            rejectTransfer(incoming.transferId(), "FILE_TRANSFER_FAILED");
            return;
        }
        metadata = incoming;
        recipient = target;
        //TODO: LOGGER PDF alımı başladı, UUID, gönderen, alıcı ve boyut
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
                    //TODO: LOGGER PDF yükleme zaman aşımı
                    rejectTransfer(metadata.transferId(), "INVALID_FILE_TRANSFER");
                    return;
                }
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
        } catch (InterruptedException e){
            //TODO: LOGGER Zaman aşımı takibi kesildi
            Thread.currentThread().interrupt();
        } catch (IOException e){
            //TODO: LOGGER Zaman aşımı yanıtı gönderilemedi
            System.err.println("PDF timeout response failed: " + e.getMessage());
        }
    }

    private static UUID transferIdPrefix(Frame frame){
        if(frame.payload().length < 16) return null;
        ByteBuffer buffer = ByteBuffer.wrap(frame.payload());
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private void rejectTransfer(UUID transferId, String errorCode) throws IOException{
        //TODO: LOGGER Reddedilen aktarımın UUID'si ve ret nedeni
        if(metadata != null && metadata.transferId().equals(transferId)) resetTransfer();
        rejectedTransferId = transferId;
        sender.sendUtf8(MessageType.ERROR, errorCode);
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
            //TODO: LOGGER PDF alım ilerlemesi, parça sırası yalnızca TRACE düzeyinde
        } catch (ProtocolException e) {
            //TODO: LOGGER Parça doğrulama hatasının nedeni
            rejectTransfer(metadata.transferId(), "INVALID_FILE_TRANSFER");
        } catch (IOException e){
            //TODO: LOGGER Geçici dosyaya yazma hatası
            rejectTransfer(metadata.transferId(), "FILE_TRANSFER_FAILED");
        }
    }

    synchronized void close(){
        //TODO: LOGGER Bağlantı kapanırken yarım kalan aktarım varsa UUID'si
        resetTransfer();
        rejectedTransferId = null;
    }

    private void resetTransfer(){
        try{
            if(receiver != null) receiver.close();
        } catch(IOException e){
            //TODO: LOGGER Geçici PDF silinemedi
            System.err.println("Could not delete temporary PDF: " + e);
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
            if(receiver != null) resetTransfer();
            sender.sendUtf8(MessageType.ERROR, "INVALID_FILE_TRANSFER");
            return;
        }

        if(receiver == null){
            sender.sendUtf8(MessageType.ERROR, "INVALID_FILE_TRANSFER");
            return;
        }

        String errorCode;
        try {
            Path path = receiver.finish(incoming);
            //TODO: LOGGER PDF boyutu ve SHA-256 doğrulandı
            if(registry.find(metadata.peerId()) != recipient || recipient.isClosed()){
                errorCode = "RECIPIENT_NOT_AVAILABLE";
            } else if(!recipient.supportsPdf()){
                errorCode = "RECIPIENT_FILE_NOT_SUPPORTED";
            } else {
                //TODO: LOGGER PDF yönlendirmesi başladı
                recipient.forwardPdf(path, metadata, sender.getClientId());
                //TODO: LOGGER PDF'nin tamamı alıcı bağlantısına yazıldı
                return;
            }
        } catch (ProtocolException e) {
            //TODO: LOGGER PDF son doğrulama hatasının nedeni
            errorCode = "INVALID_FILE_TRANSFER";
        } catch (ForwardException e) {
            //TODO: LOGGER PDF yönlendirme hatası, UUID ve başarısız çerçeve türü
            errorCode = "FORWARD_FAILED";
        } catch (IOException e) {
            //TODO: LOGGER PDF dosyası okunamadı
            errorCode = "FILE_TRANSFER_FAILED";
        } finally {
            resetTransfer();
        }
        sender.sendUtf8(MessageType.ERROR, errorCode);
    }
}
