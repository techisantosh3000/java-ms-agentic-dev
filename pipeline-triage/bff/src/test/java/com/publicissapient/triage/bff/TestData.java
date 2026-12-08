package com.publicissapient.triage.bff;

import com.publicissapient.triage.bff.client.DownstreamException;
import org.springframework.http.HttpStatus;

/** Test data builders of the bff module. */
public final class TestData {

    private TestData() {
    }

    public static DownstreamException failure(String target, int status) {
        return new DownstreamException(target, HttpStatus.valueOf(status), "failed", null);
    }
}
