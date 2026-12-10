package com.ktu.haberlesme.protocol;

import java.net.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

public record FileStartPayload(
    UUID transferId,
    String peerId, // Duruma gore alici ya da gondereni temsilen
    String fileName,
    long fileSize,
    byte[] sha256
) {

    public FileStartPayload {
        if(peerId == null || !peerId.matches("[A-Za-z0-9_-]{1,32}")) {
            throw new IllegalArgumentException("Invalid peer ID");
        }
        Objects.requireNonNull(transferId, "transferId");
        Objects.requireNonNull(peerId, "peerId");
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(fileSize, "fileSize");
        Objects.requireNonNull(sha256, "sha256");

    }

    /* 
        neden TextPayload.decode()'da yazdigimdan farkli bir sekilde verileri okudum bilmiyorum.
        idBytes maksimum 32 byte olabileceginden max 32 byte tasarruf etmek icin ugrasmayacagim.
        zaten int idStart gibi bir sey kullansam her turlu 4 byte degisken olusturucaktim.
    */
    public static FileStartPayload decode(byte[] payload) throws ProtocolException{
        var buffer = ByteBuffer.wrap(payload);

        if(buffer.remaining() < 61) throw new ProtocolException("Invalid payload size");
        UUID transferId = new UUID(buffer.getLong(), buffer.getLong());

        int idLenght = Byte.toUnsignedInt(buffer.get());
        if(idLenght < 1 || idLenght > 32 || buffer.remaining() < idLenght){
            throw new ProtocolException("Invalid ID Lenght");
        }
        byte[] idBytes = new byte[idLenght];
        buffer.get(idBytes, 0, idLenght);
        String id = new String(idBytes, StandardCharsets.US_ASCII); // consturctorda kontrol edildigi icin bir daha ascii decoder kullanmadim

        int fileNameLength = Short.toUnsignedInt(buffer.getShort());
        if (fileNameLength < 1 || fileNameLength > 255) {
            throw new ProtocolException("Invalid file name length");
        }

        if (buffer.remaining() != fileNameLength + Long.BYTES + 32) {
            throw new ProtocolException("Invalid file metadata length");
        }

        String fileName;
        try {
            fileName = StandardCharsets.UTF_8.newDecoder().decode(buffer.slice(buffer.position(), fileNameLength)).toString();
        } catch (CharacterCodingException e) {
            throw new ProtocolException("Invalid UTF-8 file name");
        }
        buffer.position(buffer.position() + fileNameLength);

        long fileSize = buffer.getLong();
        if(fileSize <= 0) throw new ProtocolException("File size must be positive");

        byte[] sha256 = new byte[32];
        buffer.get(sha256);

        try {
            return new FileStartPayload(transferId, id, fileName, fileSize, sha256);
        } catch (IllegalArgumentException e) {
            throw new ProtocolException(e.getMessage());
        }
    }
}