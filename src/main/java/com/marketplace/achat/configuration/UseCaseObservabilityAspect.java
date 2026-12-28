package com.marketplace.achat.configuration;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * Cross-cutting AOP aspect strictly limited to structured execution timing and operation outcome logging.
 * Contains ZERO business logic and NEVER logs method parameters (preventing accidental PII or token leakage).
 */
@Aspect
@Component
public class UseCaseObservabilityAspect {

    private static final Logger log = LoggerFactory.getLogger(UseCaseObservabilityAspect.class);

    @Around("execution(* com.marketplace.achat.application.usecase.*.*(..))")
    public Object observeUseCaseExecution(ProceedingJoinPoint pjp) throws Throwable {
        String operation = pjp.getSignature().getDeclaringType().getSimpleName() + "." + pjp.getSignature().getName();
        long startNanos = System.nanoTime();
        String correlationId = MDC.get("correlationId");
        try {
            Object result = pjp.proceed();
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.info("service=achat-service operation={} correlationId={} result=SUCCESS durationMs={}",
                    operation, correlationId != null ? correlationId : "none", durationMs);
            return result;
        } catch (Throwable ex) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            log.warn("service=achat-service operation={} correlationId={} result=FAILURE errorType={} durationMs={}",
                    operation, correlationId != null ? correlationId : "none", ex.getClass().getSimpleName(), durationMs);
            throw ex;
        }
    }
}
