package com.marketplace.achat.application.dto;

import com.marketplace.achat.domain.shared.CustomerId;

/**
 * Security identity projection extracted from the authenticated JWT principal
 * and/or guest HTTP credential headers. Never constructed from untrusted JSON body fields.
 */
public record AuthenticatedBuyer(
        CustomerId customerId,
        boolean admin,
        String guestSessionRef,
        String guestAccessToken
) {
    public static AuthenticatedBuyer registered(CustomerId customerId, boolean admin) {
        return new AuthenticatedBuyer(customerId, admin, null, null);
    }

    public static AuthenticatedBuyer adminUser(CustomerId customerId) {
        return new AuthenticatedBuyer(customerId, true, null, null);
    }

    public static AuthenticatedBuyer guest(String guestSessionRef, String guestAccessToken) {
        return new AuthenticatedBuyer(null, false, guestSessionRef, guestAccessToken);
    }

    public static AuthenticatedBuyer anonymous() {
        return new AuthenticatedBuyer(null, false, null, null);
    }

    public boolean isRegistered() {
        return customerId != null;
    }

    public boolean hasGuestAccessToken() {
        return guestAccessToken != null && !guestAccessToken.isBlank();
    }

    public boolean hasGuestSessionRef() {
        return guestSessionRef != null && !guestSessionRef.isBlank();
    }

    public boolean hasAnyCredentials() {
        return isRegistered() || admin || hasGuestAccessToken() || hasGuestSessionRef();
    }
}
