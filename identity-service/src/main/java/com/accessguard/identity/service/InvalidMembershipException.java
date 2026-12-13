package com.accessguard.identity.service;

public class InvalidMembershipException extends RuntimeException {

    public InvalidMembershipException(String message) {
        super(message);
    }
}
