package com.marketplace.achat.domain.order;

import com.marketplace.achat.domain.shared.DomainRuleViolationException;

/**
 * Immutable purchase-time delivery address snapshot.
 */
public record AddressSnapshot(
        String street,
        String city,
        String postalCode,
        String country
) {
    public AddressSnapshot {
        street = requireBounded(street, "street", 255);
        city = requireBounded(city, "city", 120);
        postalCode = requireBounded(postalCode, "postalCode", 32);
        country = requireBounded(country, "country", 64).toUpperCase();
    }

    public String formattedSummary() {
        return street + ", " + postalCode + " " + city + ", " + country;
    }

    private static String requireBounded(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new DomainRuleViolationException("Delivery address " + field + " must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new DomainRuleViolationException("Delivery address " + field + " exceeds " + maxLength + " characters");
        }
        return trimmed;
    }
}
