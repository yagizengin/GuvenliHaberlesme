package com.ktu.haberlesme.server;

import java.io.IOException;

final class ForwardException extends IOException {
    ForwardException(String message, Throwable cause) {
        super(message, cause);
    }
}
