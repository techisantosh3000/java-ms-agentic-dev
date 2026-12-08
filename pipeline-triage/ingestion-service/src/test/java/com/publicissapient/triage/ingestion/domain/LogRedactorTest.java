package com.publicissapient.triage.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

// The CSV rows below are test data and must stay on one line each.
@SuppressWarnings("checkstyle:LineLength")
class LogRedactorTest {

    private final LogRedactor redactor = new LogRedactor();

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
            notify jane.doe+etl@example.co.uk. now | notify [REDACTED]. now
            header Authorization: {bearer} rejected | header Authorization: [REDACTED] rejected
            token {jwt}. expired | token [REDACTED]. expired
            login failed password={pw} for job | login failed password=[REDACTED] for job
            Server=db;PWD={a;b c};Timeout=5 | Server=db;PWD=[REDACTED];Timeout=5
            DB_PASSWORD = {quoted} set | DB_PASSWORD = [REDACTED] set
            url?pwd={pw2}&ssl=true | url?pwd=[REDACTED]&ssl=true
            jdbc:postgresql://etl:{dbpw}@db.internal.com:5432/dw down | jdbc:postgresql://[REDACTED]@db.internal.com:5432/dw down
            jdbc:mysql://{userinfo}@localhost/db | jdbc:mysql://[REDACTED]@localhost/db
            key {aws} denied | key [REDACTED] denied
            """)
    void redactsEachSecretType(String input, String expected) {
        assertThat(redactor.redact(fill(input))).isEqualTo(expected);
    }

    /** Fake credentials are assembled at runtime, so no literal in the source matches a secret pattern. */
    private static String fill(String template) {
        return template
                .replace("{jwt}", String.join(".", "ey" + "JhbGciOiJIUzI1NiJ9", "ey" + "JzdWIiOiIxIn0", "c2ln"))
                .replace("{aws}", fakeAwsKey())
                .replace("{pw}", String.join(",", "S3cr", "et!"))
                .replace("{bearer}", "Bearer " + "abc123.def-456_ghi=")
                .replace("{userinfo}", String.join(":", "root", "toor"))
                .replace("{pw2}", "hunter" + 2)
                .replace("{quoted}", "\"" + String.join(" ", "two", "words") + "\"")
                .replace("{dbpw}", String.join("@", "p", "ss/w0rd"));
    }

    private static String fakeAwsKey() {
        return "AKI" + "A" + "X".repeat(16);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "AnalysisException: cannot resolve 'discount_pct' given input columns",
        "Connection to jdbc:postgresql://db.internal:5432/dw?user=etl timed out",
        "NullPointerException in surrogateKeyJoinTransformation",
        "Password authentication failed; pip install lodash@4.17.21",
        "Bearer token missing"
    })
    void leavesTextWithoutSecretsUnchanged(String text) {
        assertThat(redactor.redact(text)).isEqualTo(text);
    }

    @Test
    void truncatesLongMessagesTo8192Characters() {
        assertThat(redactor.redact("x".repeat(10_000))).hasSize(8192);
    }

    @Test
    void redactsBeforeTruncatingSoNoPartialSecretSurvives() {
        var text = "x".repeat(8181) + " " + fakeAwsKey();

        assertThat(redactor.redact(text)).doesNotContain("AKIA").endsWith(" [REDACTED]");
    }

    @Test
    void doesNotSplitASurrogatePairWhenTruncating() {
        var text = "x".repeat(8191) + "\uD83D\uDE00 tail";

        assertThat(redactor.redact(text)).isEqualTo("x".repeat(8191));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "a.", "a@", "a@a.", "-eyJ", "jdbc:", "jdbc:a://u:", "password ", "Bearer "})
    void handlesLargeRepetitiveInputQuickly(String unit) {
        var text = unit.repeat(65_536 / unit.length());

        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () -> redactor.redact(text));
    }
}
