package com.publicissapient.triage.common.exception;

/** The request payload exceeds the accepted size (HTTP 413). */
public class PayloadTooLargeException extends RuntimeException {

    public PayloadTooLargeException(String message) {
        super(message);
    }
}
