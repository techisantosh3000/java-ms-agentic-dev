package com.publicissapient.triage.diagnosis.archive;

/** The object store did not take an object. The caller must not treat the object as archived. */
public class LogArchiveUnavailableException extends RuntimeException {

    LogArchiveUnavailableException(String reason, Throwable cause) {
        super("The log archive did not store the object: " + reason, cause);
    }
}
