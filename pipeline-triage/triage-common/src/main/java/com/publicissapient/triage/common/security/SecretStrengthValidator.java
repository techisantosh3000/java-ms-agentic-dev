package com.publicissapient.triage.common.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Refuses to start the application when a configured secret is weak. Messages name the property and the broken rule,
 * never the value. A property that is unset or blank is not "configured" and is left to the component that needs it.
 * Only the explicitly activated profile {@code local-insecure} turns the refusal into a warning.
 */
public final class SecretStrengthValidator {

    static final String RELAXED_PROFILE = "local-insecure";
    static final int MIN_LENGTH = 16;
    static final int MIN_DISTINCT_CHARACTERS = 6;

    /** Spring property names and the file names under /run/secrets (config/secrets.manifest.yaml). */
    static final List<String> PROPERTIES = List.of(
            "spring.datasource.password",
            "spring.data.redis.password",
            "DB_PASSWORD",
            "TRIAGE_BFF_CLIENT_SECRET",
            "LOG_ARCHIVE_ACCESS_KEY",
            "LOG_ARCHIVE_SECRET_KEY");

    private static final Set<String> DENIED = Set.of(
            "admin", "administrator", "password", "passwd", "pass", "changeme", "change", "me", "secret", "test",
            "root", "postgres", "minioadmin", "guest", "default", "example", "qwerty", "letmein", "welcome", "demo");

    private static final Logger log = LoggerFactory.getLogger(SecretStrengthValidator.class);

    private SecretStrengthValidator() {
    }

    public static void validate(Environment environment) {
        List<String> weak = new ArrayList<>();
        for (String property : PROPERTIES) {
            String value = environment.getProperty(property);
            if (value != null && !value.isBlank()) {
                weakness(value).ifPresent(reason -> weak.add(property + " " + reason));
            }
        }
        if (weak.isEmpty()) {
            return;
        }
        String message = "Weak secret(s): " + String.join("; ", weak)
                + ". Generate them with scripts/secrets/triage_secrets.py (docs/SECRETS.md).";
        if (environment.acceptsProfiles(Profiles.of(RELAXED_PROFILE))) {
            log.warn("{} Starting anyway because profile {} is active.", message, RELAXED_PROFILE);
            return;
        }
        throw new IllegalStateException(message);
    }

    /** The first rule the value breaks, or empty when it is acceptable. */
    static Optional<String> weakness(String value) {
        if (isDenied(value)) {
            return Optional.of("is a well-known value");
        }
        if (value.length() < MIN_LENGTH) {
            return Optional.of("is shorter than " + MIN_LENGTH + " characters");
        }
        if (value.chars().distinct().count() < MIN_DISTINCT_CHARACTERS) {
            return Optional.of("has fewer than " + MIN_DISTINCT_CHARACTERS + " different characters");
        }
        return Optional.empty();
    }

    /** A deny-list word, alone or repeated or combined with others, with any digits and punctuation around it. */
    private static boolean isDenied(String value) {
        String letters = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
        if (letters.isEmpty()) {
            return false;
        }
        boolean[] reachable = new boolean[letters.length() + 1];
        reachable[0] = true;
        for (int start = 0; start < letters.length(); start++) {
            if (!reachable[start]) {
                continue;
            }
            for (String word : DENIED) {
                if (letters.startsWith(word, start)) {
                    reachable[start + word.length()] = true;
                }
            }
        }
        // Random values with few letters (hex, base64) must not be rejected because two of them spell "me".
        return reachable[letters.length()] && letters.length() * 2 >= value.length();
    }
}
