package com.marketplace.achat.configuration;

import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Protects unauthenticated guest checkout and guest order lookup endpoints against brute-force
 * and abuse using per-client Resilience4j rate limiters (returns HTTP 429 Too Many Requests).
 */
@Component
public class GuestEndpointRateLimitingFilter extends OncePerRequestFilter {

    private final boolean enabled;
    private final int limitForPeriod;
    private final Duration refreshPeriod;
    private final Map<String, RateLimiter> limitersByKey = new ConcurrentHashMap<>();

    public GuestEndpointRateLimitingFilter(
            @Value("${achat.security.guest-rate-limit.enabled:true}") boolean enabled,
            @Value("${achat.security.guest-rate-limit.limit-for-period:30}") int limitForPeriod,
            @Value("${achat.security.guest-rate-limit.refresh-period-seconds:60}") long refreshPeriodSeconds
    ) {
        this.enabled = enabled;
        this.limitForPeriod = limitForPeriod;
        this.refreshPeriod = Duration.ofSeconds(refreshPeriodSeconds);
    }

    public void reset() {
        limitersByKey.clear();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!enabled || !isGuestProtectedEndpoint(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientKey = resolveClientKey(request);
        RateLimiter limiter = limitersByKey.computeIfAbsent(clientKey, this::createLimiter);

        if (!limiter.acquirePermission()) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.getWriter().write("""
                    {"type":"about:blank","title":"Too Many Requests","status":429,"detail":"Guest endpoint rate limit exceeded. Please retry later."}
                    """);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean isGuestProtectedEndpoint(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            return false; // Authenticated registered customer / admin
        }
        String path = request.getRequestURI();
        String method = request.getMethod();
        boolean isGuestCheckout = HttpMethod.POST.matches(method) && "/api/v1/orders".equals(path);
        boolean isGuestLookup = HttpMethod.GET.matches(method) && path.startsWith("/api/v1/orders/");
        return isGuestCheckout || isGuestLookup;
    }

    private String resolveClientKey(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        String ip = (forwarded != null && !forwarded.isBlank())
                ? forwarded.split(",")[0].trim()
                : request.getRemoteAddr();
        return ip + ":" + request.getMethod() + ":" + (request.getRequestURI().startsWith("/api/v1/orders/") ? "lookup" : "checkout");
    }

    private RateLimiter createLimiter(String key) {
        RateLimiterConfig config = RateLimiterConfig.custom()
                .limitForPeriod(limitForPeriod)
                .limitRefreshPeriod(refreshPeriod)
                .timeoutDuration(Duration.ZERO)
                .build();
        return RateLimiter.of("guest-" + key, config);
    }
}
