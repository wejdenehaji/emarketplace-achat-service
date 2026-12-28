package com.marketplace.achat.application.exception;

public class ExternalDependencyException extends RuntimeException {

    private final String dependencyName;

    public ExternalDependencyException(String dependencyName, String message) {
        super(message);
        this.dependencyName = dependencyName;
    }

    public ExternalDependencyException(String dependencyName, String message, Throwable cause) {
        super(message, cause);
        this.dependencyName = dependencyName;
    }

    public String getDependencyName() {
        return dependencyName;
    }
}
