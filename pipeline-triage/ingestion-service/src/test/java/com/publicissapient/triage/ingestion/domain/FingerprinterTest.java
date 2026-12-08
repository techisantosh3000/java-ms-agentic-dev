package com.publicissapient.triage.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Orchestrator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class FingerprinterTest {

    private final Fingerprinter fingerprinter = new Fingerprinter();

    private static NormalisedFailure failure(Orchestrator orchestrator, String taskId, String runId, String error) {
        return new NormalisedFailure(orchestrator, "sales_daily_load", taskId, runId, 1, Instant.EPOCH, error, null);
    }

    @Test
    void sameErrorWithDifferentTimestampsRunNumbersAndUuidsHasTheSameFingerprint() {
        var first = failure(Orchestrator.AIRFLOW, "load_orders", "run-1",
                "Run 17 failed at 2026-11-26T02:14:05.123Z id 3f2b8c1e-9d4a-4e6b-8a1f-0c2d4e6f8a1b commit a1b2c3d4e5");
        var second = failure(Orchestrator.AIRFLOW, "load_orders", "run-2",
                "Run 2048 failed at 2027-01-03 23:00:59+05:30 id 11111111-2222-3333-4444-555555555555"
                        + " commit ffee0099aa");

        assertThat(fingerprinter.fingerprint(first)).isEqualTo(fingerprinter.fingerprint(second));
    }

    @Test
    void differentTaskOrOrchestratorOrErrorHasADifferentFingerprint() {
        var base = fingerprinter.fingerprint(failure(Orchestrator.AIRFLOW, "load_orders", "r", "boom"));

        assertThat(fingerprinter.fingerprint(failure(Orchestrator.AIRFLOW, "load_items", "r", "boom")))
                .isNotEqualTo(base);
        assertThat(fingerprinter.fingerprint(failure(Orchestrator.ADF, "load_orders", "r", "boom")))
                .isNotEqualTo(base);
        assertThat(fingerprinter.fingerprint(failure(Orchestrator.AIRFLOW, "load_orders", "r", "bang")))
                .isNotEqualTo(base);
    }

    @Test
    void fingerprintIsTheLowercaseSha256OfTheIdentity() {
        var fingerprint = fingerprinter.fingerprint(failure(Orchestrator.GENERIC, "t", "r", "Boom 7"));

        // SHA-256 of "generic|sales_daily_load|t|boom <n>"
        assertThat(fingerprint)
                .matches("^[a-f0-9]{64}$")
                .isEqualTo(sha256Hex("generic|sales_daily_load|t|boom <n>"));
    }

    @Test
    void normaliseReplacesVolatilePartsAndCollapsesWhitespace() {
        var normalised = fingerprinter.normalise(
                "  Task  FAILED\n\tat 2026-11-26T02:00:00Z uuid=3F2B8C1E-9D4A-4E6B-8A1F-0C2D4E6F8A1B "
                        + "addr 0x7FFE12345678 hash deadbeef01 rows 123456789 code 42 ");

        assertThat(normalised).isEqualTo(
                "task failed at <ts> uuid=<uuid> addr <hex> hash <hex> rows <n> code <n>");
    }

    @Test
    void normaliseKeepsOnlyTheFirst500Characters() {
        assertThat(fingerprinter.normalise("z".repeat(600))).hasSize(500);
    }

    private static String sha256Hex(String text) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
