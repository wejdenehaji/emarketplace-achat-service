package com.marketplace.achat.domain.order;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;

/**
 * Immutable purchase-time buyer contact snapshot.
 * Preserved historically even if a registered Client later updates or deletes their profile,
 * or for guest buyers who have no Client account.
 */
public record BuyerSnapshot(
        String fullName,
        String email,
        String phone
) {
    public BuyerSnapshot {
        if (fullName == null || fullName.isBlank()) {
            throw new DomainRuleViolationException("Buyer fullName must not be blank");
        }
        fullName = fullName.trim();
        if (fullName.length() > 200) {
            throw new DomainRuleViolationException("Buyer fullName exceeds 200 characters");
        }
        if (email == null || email.isBlank() || !email.contains("@") || email.trim().length() > 254) {
            throw new DomainRuleViolationException("Buyer email must be a valid email address");
        }
        email = email.trim().toLowerCase();
        if (phone == null || phone.isBlank()) {
            throw new DomainRuleViolationException("Buyer phone must not be blank");
        }
        phone = phone.trim();
        if (phone.length() > 40) {
            throw new DomainRuleViolationException("Buyer phone exceeds 40 characters");
        }
    }
}
