package com.marketplace.achat.domain.shared;

public class IllegalStateTransitionException extends DomainException {

    public IllegalStateTransitionException(String message) {
        super("ILLEGAL_STATE_TRANSITION", message);
    }

    public IllegalStateTransitionException(String errorCode, String message) {
        super(errorCode, message);
    }
}
