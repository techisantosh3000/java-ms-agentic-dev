package com.publicissapient.triage.diagnosis;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.diagnosis.domain.RuleClassifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Second half of the replay: the same 200 SYNTHETIC events (committed by ingestion-service's OutcomeReplayTest) through
 * the real rule classifier, measuring how many are categorised by a rule alone (no known fix, no LLM).
 */
class OutcomeReplayTest {

    private static final Path ROOT = Path.of("..");
    private static final Path DATA = ROOT.resolve("test-data/replay/failures-200.tsv");
    private static final Path REPORT = ROOT.resolve("docs/evidence/outcomes-replay.md");

    @Test
    void replayMeasuresRuleDiagnosisCoverage() throws IOException {
        var events = Files.readAllLines(DATA, StandardCharsets.UTF_8);
        assertThat(events).hasSize(200);
        var classifier = new RuleClassifier();
        var perLabel = new TreeMap<String, int[]>();
        var matched = 0;
        var agreeing = 0;
        for (var line : events) {
            var columns = line.split("\t", -1);
            var label = columns[5];
            var result = classifier.classify(columns[6]);
            var counts = perLabel.computeIfAbsent(label, key -> new int[2]);
            counts[0]++;
            if (result.isPresent()) {
                counts[1]++;
                matched++;
                if (result.get().category().name().equals(label)) {
                    agreeing++;
                }
            }
        }
        // Templates written for a rule are all matched by their own category; the others match no rule.
        assertThat(agreeing).isEqualTo(matched);
        assertThat(perLabel.get("UNCLASSIFIED")[1]).isZero();

        var body = new StringBuilder(String.format(Locale.ROOT, """
                | Measure | Value |
                |---|---|
                | Events replayed (SYNTHETIC) | %d |
                | Categorised by a rule | %d |
                | Left for the LLM or the fallback | %d |
                | Rule-diagnosis coverage | %.1f %% |
                | Rule category equal to the generator's own label, among matched events | %d of %d |

                | Generator label | Events | Matched by a rule |
                |---|---|---|
                """, events.size(), matched, events.size() - matched, 100.0 * matched / events.size(),
                agreeing, matched));
        perLabel.forEach((label, counts) -> body.append("| ").append(label).append(" | ").append(counts[0])
                .append(" | ").append(counts[1]).append(" |\n"));
        writeSection("rules", body.toString());
    }

    private static void writeSection(String name, String body) throws IOException {
        var open = "<!-- replay:" + name + " -->";
        var close = "<!-- /replay:" + name + " -->";
        var text = Files.readString(REPORT, StandardCharsets.UTF_8).replace("\r\n", "\n");
        var start = text.indexOf(open);
        var end = text.indexOf(close);
        assertThat(start >= 0 && end > start).as("markers for %s in %s", name, REPORT).isTrue();
        var updated = text.substring(0, start + open.length()) + "\n" + body + text.substring(end);
        Files.writeString(REPORT, updated, StandardCharsets.UTF_8);
    }
}
