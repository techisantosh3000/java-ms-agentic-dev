package com.publicissapient.triage.common.exception;

/** A lifecycle status change that is not allowed (HTTP 409). */
public class IllegalStateTransitionException extends RuntimeException {

    public IllegalStateTransitionException(String message) {
        super(message);
    }
}
