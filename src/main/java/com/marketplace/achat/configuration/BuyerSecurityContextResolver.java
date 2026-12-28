package com.marketplace.achat.configuration;

import com.marketplace.achat.application.dto.AuthenticatedBuyer;
import com.marketplace.achat.domain.shared.CustomerId;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Resolves the caller's {@link AuthenticatedBuyer} projection from Spring Security's JWT principal
 * and/or guest HTTP credential headers (X-Guest-Session-Id, X-Guest-Access-Token).
 * Registered CustomerId is strictly sourced from the verified JWT subject claim, never from JSON request bodies.
 */
@Component
public class BuyerSecurityContextResolver {

    public static final String HEADER_GUEST_SESSION_ID = "X-Guest-Session-Id";
    public static final String HEADER_GUEST_ACCESS_TOKEN = "X-Guest-Access-Token";

    public AuthenticatedBuyer resolveCurrentBuyer() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String guestSession = currentHeader(HEADER_GUEST_SESSION_ID);
        String guestAccessToken = currentHeader(HEADER_GUEST_ACCESS_TOKEN);

        if (authentication != null && authentication.isAuthenticated() && authentication.getPrincipal() instanceof Jwt jwt) {
            String sub = jwt.getSubject();
            CustomerId customerId = (sub != null && !sub.isBlank()) ? CustomerId.fromString(sub) : null;
            boolean isAdmin = authentication.getAuthorities().stream()
                    .map(GrantedAuthority::getAuthority)
                    .anyMatch("ROLE_ADMIN"::equals);
            return new AuthenticatedBuyer(customerId, isAdmin, guestSession, guestAccessToken);
        }

        if ((guestSession != null && !guestSession.isBlank()) || (guestAccessToken != null && !guestAccessToken.isBlank())) {
            return AuthenticatedBuyer.guest(guestSession, guestAccessToken);
        }

        return AuthenticatedBuyer.anonymous();
    }

    private String currentHeader(String headerName) {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest request = attrs.getRequest();
            String value = request.getHeader(headerName);
            return (value != null && !value.isBlank()) ? value.trim() : null;
        }
        return null;
    }
}
