package com.ktu.haberlesme.protocol;

import java.util.Objects;

public record Frame(MessageType type, byte[] payload) {
    public Frame {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(payload, "payload");
    }
}