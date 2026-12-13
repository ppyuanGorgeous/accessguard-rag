package com.accessguard.permissionsync.sync;

public class SyncFailureException extends RuntimeException {

    public SyncFailureException(String message) {
        super(message);
    }

    public SyncFailureException(String message, Throwable cause) {
        super(message, cause);
    }
}
