package com.marketplace.achat.domain.order;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Expiring guest access grant persisted only as a SHA-256 hash.
 * Raw guest access tokens are never stored in the database or logged.
 */
public record GuestAccessGrant(
        String tokenHash,
        Instant expiresAt
) {
    public GuestAccessGrant {
        if (tokenHash == null || tokenHash.isBlank()) {
            throw new DomainRuleViolationException("GuestAccessGrant tokenHash must not be blank");
        }
        tokenHash = tokenHash.trim();
        if (expiresAt == null) {
            throw new DomainRuleViolationException("GuestAccessGrant expiresAt must not be null");
        }
    }

    public boolean matchesHashAndValidAt(String candidateHash, Instant now) {
        if (candidateHash == null || candidateHash.isBlank() || now == null) {
            return false;
        }
        if (!now.isBefore(expiresAt)) {
            return false;
        }
        return MessageDigest.isEqual(
                tokenHash.getBytes(StandardCharsets.UTF_8),
                candidateHash.trim().getBytes(StandardCharsets.UTF_8)
        );
    }
}
