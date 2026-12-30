package com.aiops.backend.exception;

// Exception levée lors d'une transition de statut ou d'un état d'incident incohérent (HTTP 409)
public class InvalidStatusTransitionException extends RuntimeException {

    public InvalidStatusTransitionException(String message) {
        super(message);
    }
}
