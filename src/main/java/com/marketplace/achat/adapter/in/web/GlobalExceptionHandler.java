package com.marketplace.achat.adapter.in.web;

import com.marketplace.achat.application.exception.AccessDeniedDomainException;
import com.marketplace.achat.application.exception.ExternalDependencyException;
import com.marketplace.achat.application.exception.IdempotencyConflictException;
import com.marketplace.achat.application.exception.ResourceNotFoundException;
import com.marketplace.achat.domain.shared.DomainRuleViolationException;
import com.marketplace.achat.domain.shared.IllegalStateTransitionException;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        ProblemDetail detail = problem(HttpStatus.BAD_REQUEST, "Validation Failed", "One or more request fields are invalid");
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError err : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.put(err.getField(), err.getDefaultMessage());
        }
        detail.setProperty("fieldErrors", fieldErrors);
        return detail;
    }

    @ExceptionHandler({MissingRequestHeaderException.class, HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ProblemDetail handleBadRequest(Exception ex) {
        return problem(HttpStatus.BAD_REQUEST, "Bad Request", ex.getMessage());
    }

    @ExceptionHandler(DomainRuleViolationException.class)
    public ProblemDetail handleDomainRule(DomainRuleViolationException ex) {
        HttpStatus status = switch (ex.getErrorCode()) {
            case "EMPTY_CART", "PRODUCT_NOT_PURCHASABLE", "PRODUCT_UNAVAILABLE", "QUOTE_EXPIRED", "CART_ITEM_NOT_FOUND" ->
                    HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_REQUEST;
        };
        ProblemDetail detail = problem(status, ex.getErrorCode(), ex.getMessage());
        detail.setProperty("errorCode", ex.getErrorCode());
        return detail;
    }

    @ExceptionHandler(IllegalStateTransitionException.class)
    public ProblemDetail handleIllegalState(IllegalStateTransitionException ex) {
        ProblemDetail detail = problem(HttpStatus.CONFLICT, ex.getErrorCode(), ex.getMessage());
        detail.setProperty("errorCode", ex.getErrorCode());
        return detail;
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    public ProblemDetail handleIdempotencyConflict(IdempotencyConflictException ex) {
        return problem(HttpStatus.CONFLICT, "Idempotency Key Conflict", ex.getMessage());
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ProblemDetail handleOptimisticLock(ObjectOptimisticLockingFailureException ex) {
        return problem(HttpStatus.CONFLICT, "Concurrent Modification",
                "Resource was modified concurrently; please reload and retry safely");
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ProblemDetail handleNotFound(ResourceNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Resource Not Found", ex.getMessage());
    }

    @ExceptionHandler(AccessDeniedDomainException.class)
    public ProblemDetail handleDomainAccessDenied(AccessDeniedDomainException ex) {
        HttpStatus status = ex.isUnauthenticated() ? HttpStatus.UNAUTHORIZED : HttpStatus.FORBIDDEN;
        return problem(status, status == HttpStatus.UNAUTHORIZED ? "Unauthorized" : "Forbidden", ex.getMessage());
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleSpringAccessDenied(AccessDeniedException ex) {
        return problem(HttpStatus.FORBIDDEN, "Forbidden", "Access denied");
    }

    @ExceptionHandler(ExternalDependencyException.class)
    public ProblemDetail handleExternalDependency(ExternalDependencyException ex) {
        ProblemDetail detail = problem(HttpStatus.SERVICE_UNAVAILABLE, "Upstream Dependency Unavailable", ex.getMessage());
        detail.setProperty("dependency", ex.getDependencyName());
        return detail;
    }

    private ProblemDetail problem(HttpStatus status, String title, String message) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setTitle(title);
        String cid = MDC.get("correlationId");
        if (cid != null) {
            detail.setProperty("correlationId", cid);
        }
        return detail;
    }
}
