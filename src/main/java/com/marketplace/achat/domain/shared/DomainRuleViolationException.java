package com.marketplace.achat.domain.shared;

public class DomainRuleViolationException extends DomainException {

    public DomainRuleViolationException(String message) {
        super("DOMAIN_RULE_VIOLATION", message);
    }

    public DomainRuleViolationException(String errorCode, String message) {
        super(errorCode, message);
    }
}
