package com.ktu.haberlesme.transfer;

import java.io.IOException;
import java.net.ProtocolException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import com.ktu.haberlesme.protocol.FileChunkPayload;
import com.ktu.haberlesme.protocol.FileEndPayload;
import com.ktu.haberlesme.protocol.FileStartPayload;
import com.ktu.haberlesme.util.Logger;

public class PdfReceiver implements AutoCloseable{
    
    private final FileStartPayload start;
    private final Path tempPath;
    private int nextChunkIndex = 0;
    private long bytesReceived = 0;

    public PdfReceiver(FileStartPayload fileStart) throws IOException{
        this.start = fileStart;
        tempPath = Files.createTempFile("haberlesme-", ".part");
    }

    @Override
    public void close() throws IOException {
        Files.deleteIfExists(tempPath);
        Logger.trace("Temporary PDF removed " + start.transferId());
    }

    public Path temporaryFile(){
        return tempPath;
    }

    public void append(FileChunkPayload chunk) throws IOException{
        if(!start.transferId().equals(chunk.transferId()))
            throw new ProtocolException("Transfer ID does not match");
        if(chunk.chunkIndex() != nextChunkIndex)
            throw new ProtocolException("Unexpected chunk index");

        byte[] data = chunk.data();
        if(data.length > start.fileSize() - bytesReceived)
            throw new ProtocolException("Chunk exceeds the declared file size");

        Files.write(tempPath, data, StandardOpenOption.APPEND);
        
        nextChunkIndex++;
        bytesReceived += data.length;
    }

    public Path finish(FileEndPayload end) throws IOException{
        if(!start.transferId().equals(end.transferId()))
            throw new ProtocolException("Transfer ID does not match");
        if(start.fileSize() != bytesReceived)
            throw new ProtocolException("File size does not match");
        
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            Logger.error("SHA-256 unavailable", e);
            throw new IllegalStateException("SHA-256 is unavailable");
        }

        try (var input = Files.newInputStream(tempPath)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }

        if(!MessageDigest.isEqual(digest.digest(), start.sha256()))
            throw new ProtocolException("SHA-256 does not match");

        return tempPath;
    }

}
