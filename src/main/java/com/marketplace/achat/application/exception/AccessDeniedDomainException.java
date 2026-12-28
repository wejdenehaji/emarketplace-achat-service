package com.marketplace.achat.application.exception;

public class AccessDeniedDomainException extends RuntimeException {

    private final boolean unauthenticated;

    public AccessDeniedDomainException(String message, boolean unauthenticated) {
        super(message);
        this.unauthenticated = unauthenticated;
    }

    public boolean isUnauthenticated() {
        return unauthenticated;
    }
}
