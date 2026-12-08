package com.publicissapient.triage.ingestion.domain;

import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Removes secrets and PII from error messages, then truncates them. Quantifiers are bounded, possessive or
 * guarded by a look-behind so that large hostile messages cannot cause runaway backtracking.
 */
@Component
public final class LogRedactor {

    private static final int MAX_LENGTH = 8192;

    private static final String MASK = "[REDACTED]";

    private record Rule(Pattern pattern, String replacement) {
        static Rule of(String regex, String replacement) {
            return new Rule(Pattern.compile(regex), replacement);
        }
    }

    /** Order matters: JDBC credentials must go before emails, which would otherwise match {@code pass@host}. */
    private static final List<Rule> RULES = List.of(
            // Bearer <token>
            Rule.of("(?i)\\bbearer\\s++[A-Za-z0-9._~+/=-]{8,}+", MASK),
            // JWT (JWS or JWE); the look-behind skips identifiers such as "KeyJoin"
            Rule.of("(?<![A-Za-z0-9])eyJ[A-Za-z0-9_-]{5,}+(?:\\.{1,2}[A-Za-z0-9_-]++){0,4}+", MASK),
            // user-info part of a JDBC URL (digits followed by a delimiter are a port, not a credential)
            Rule.of("(?i)(jdbc:[a-z0-9:._-]{1,100}+//)[^\\s:/@;?]{1,256}+:(?!\\d{1,5}[/;?,])\\S{0,512}@",
                    "$1" + MASK + "@"),
            // password=... and pwd=...; the value may be quoted or wrapped in braces
            Rule.of("(?i)(password|pwd)(\\s*+=\\s*+)(?:\"[^\"]*+\"|'[^']*+'|\\{[^}]*+\\}|[^\\s;&]++)",
                    "$1$2" + MASK),
            // AWS access key id
            Rule.of("AKIA[0-9A-Z]{16}", MASK),
            // email address
            Rule.of("(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]++@(?:[A-Za-z0-9-]{1,63}\\.){1,10}[A-Za-z]{2,63}", MASK));

    /** Returns the text with every secret replaced by {@code [REDACTED]}, at most 8192 characters long. */
    public String redact(String text) {
        var result = text;
        for (var rule : RULES) {
            result = rule.pattern().matcher(result).replaceAll(rule.replacement());
        }
        // Truncate last, so that a secret straddling the limit cannot survive in part.
        return truncate(result);
    }

    private static String truncate(String text) {
        if (text.length() <= MAX_LENGTH) {
            return text;
        }
        // Never cut a surrogate pair in half.
        var end = Character.isHighSurrogate(text.charAt(MAX_LENGTH - 1)) ? MAX_LENGTH - 1 : MAX_LENGTH;
        return text.substring(0, end);
    }
}
