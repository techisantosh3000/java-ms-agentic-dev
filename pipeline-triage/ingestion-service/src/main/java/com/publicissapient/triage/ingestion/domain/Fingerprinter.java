package com.publicissapient.triage.ingestion.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Builds a stable identity for a failure, ignoring the parts of an error that change from run to run. */
@Component
public final class Fingerprinter {

    private static final int MAX_NORMALISED_LENGTH = 500;

    private static final Pattern UUIDS = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** ISO-8601 date, optionally followed by a time and zone (the input is already lowercase). */
    private static final Pattern TIMESTAMPS = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}(?:[t ]\\d{2}:\\d{2}(?::\\d{2}(?:[.,]\\d++)?)?(?:z|[+-]\\d{2}(?::?\\d{2})?)?)?");

    /** Hex tokens of 8+ characters. Without a 0x prefix a letter is required: all-digit tokens are numbers. */
    private static final Pattern HEX = Pattern.compile(
            "(?<![0-9a-z])(?:0x[0-9a-f]{8,}+|(?=[0-9]*+[a-f])[0-9a-f]{8,}+)(?![0-9a-z])");

    private static final Pattern NUMBERS = Pattern.compile("\\d++");

    private static final Pattern WHITESPACE = Pattern.compile("\\s++");

    /**
     * Lowercases the error, replaces UUIDs, timestamps, hex tokens and numbers with placeholders, collapses
     * whitespace and keeps the first 500 characters.
     */
    public String normalise(String error) {
        var text = error.toLowerCase(Locale.ROOT);
        text = UUIDS.matcher(text).replaceAll("<uuid>");
        text = TIMESTAMPS.matcher(text).replaceAll("<ts>");
        text = HEX.matcher(text).replaceAll("<hex>");
        text = NUMBERS.matcher(text).replaceAll("<n>");
        text = WHITESPACE.matcher(text).replaceAll(" ").strip();
        return text.length() <= MAX_NORMALISED_LENGTH ? text : text.substring(0, MAX_NORMALISED_LENGTH);
    }

    /** Lowercase hex SHA-256 of {@code orchestrator|pipelineId|taskId|normalisedError}. */
    public String fingerprint(NormalisedFailure f) {
        var identity = String.join("|",
                f.orchestrator().value(), f.pipelineId(), f.taskId(), normalise(f.errorMessage()));
        return HexFormat.of().formatHex(sha256().digest(identity.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
