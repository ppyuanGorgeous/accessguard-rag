package com.accessguard.identity.service;

public class DuplicateExternalIdException extends RuntimeException {

    public DuplicateExternalIdException(String message) {
        super(message);
    }
}
