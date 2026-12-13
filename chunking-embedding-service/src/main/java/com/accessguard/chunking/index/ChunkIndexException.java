package com.accessguard.chunking.index;

public class ChunkIndexException extends RuntimeException {

    public ChunkIndexException(String message) {
        super(message);
    }

    public ChunkIndexException(String message, Throwable cause) {
        super(message, cause);
    }
}
