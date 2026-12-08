package com.publicissapient.triage.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import com.publicissapient.triage.common.event.Orchestrator;
import com.publicissapient.triage.ingestion.domain.Fingerprinter;
import com.publicissapient.triage.ingestion.domain.LogRedactor;
import com.publicissapient.triage.ingestion.domain.NormalisedFailure;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Outcome O1: replays 200 SYNTHETIC failure events, generated from a fixed random seed, through the real redaction and
 * fingerprint code and records the duplicate-alert reduction in docs/evidence/outcomes-replay.md. The data set is
 * committed (test-data/replay) so that diagnosis-service replays the same events through the rule classifier.
 */
class OutcomeReplayTest {

    private static final long SEED = 20261201L;
    private static final int EVENTS = 200;
    private static final Path ROOT = Path.of("..");
    private static final Path DATA = ROOT.resolve("test-data/replay/failures-200.tsv");
    private static final Path REPORT = ROOT.resolve("docs/evidence/outcomes-replay.md");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(uuid|ts|num|hex|word)}");

    /** One underlying fault. Placeholders in the message change from run to run. */
    private record Fault(String label, Orchestrator orchestrator, String pipeline, String task, String message) {
    }

    private static final List<Fault> FAULTS = List.of(
            new Fault("SCHEMA_DRIFT", Orchestrator.AIRFLOW, "sales_daily", "load_orders",
                    "column \"discount_code\" does not exist at character {num} (query id {uuid})"),
            new Fault("SCHEMA_DRIFT", Orchestrator.DATABRICKS, "customer_360_job", "merge_silver",
                    "cannot resolve 'region_id' given input columns at {ts}"),
            new Fault("DATA_QUALITY", Orchestrator.ADF, "finance_ledger", "validate_batch",
                    "expectation failed: {num} rows with null amount in batch {num}"),
            new Fault("DATA_QUALITY", Orchestrator.AIRFLOW, "crm_sync", "upsert_contacts",
                    "duplicate key value violates unique constraint on contact id {num}"),
            new Fault("UPSTREAM_DELAY", Orchestrator.AIRFLOW, "inventory_snapshot", "wait_for_export",
                    "Sensor wait_for_export timed out after {num} seconds"),
            new Fault("UPSTREAM_DELAY", Orchestrator.ADF, "marketing_feed", "copy_landing",
                    "file not found in landing zone: feed generated {ts}"),
            new Fault("TRANSIENT_INFRA", Orchestrator.AIRFLOW, "partner_feed_sync", "fetch_partner_orders",
                    "503 Server Error: Service Unavailable for url /v2/orders?since={ts} (request id {uuid})"),
            new Fault("TRANSIENT_INFRA", Orchestrator.DATABRICKS, "customer_360_job", "write_delta_gold",
                    "java.net.SocketException: Connection reset while writing log {num} trace {hex}"),
            new Fault("TRANSIENT_INFRA", Orchestrator.ADF, "finance_ledger", "publish_marts",
                    "request throttled by the warehouse, retry after {num} ms"),
            new Fault("RESOURCE_EXHAUSTION", Orchestrator.DATABRICKS, "clickstream_agg", "sessionise",
                    "java.lang.OutOfMemoryError: Java heap space in stage {num} task {num}"),
            new Fault("RESOURCE_EXHAUSTION", Orchestrator.AIRFLOW, "ml_features", "build_matrix",
                    "OSError: [Errno 28] No space left on device while spilling block {hex}"),
            new Fault("AUTH_PERMISSION", Orchestrator.ADF, "hr_payroll", "copy_to_lake",
                    "403 Forbidden: access denied for the managed identity, activity {uuid}"),
            new Fault("AUTH_PERMISSION", Orchestrator.AIRFLOW, "reporting_export", "upload_report",
                    "permission denied on bucket path run {num}"),
            new Fault("CODE_DEFECT", Orchestrator.AIRFLOW, "pricing_model", "score",
                    "KeyError: 'currency' in transform.py line {num}"),
            new Fault("CODE_DEFECT", Orchestrator.DATABRICKS, "returns_etl", "enrich",
                    "java.lang.NullPointerException at Enrich.apply(Enrich.java:{num})"),
            // Faults no rule is written for: they reach the LLM or the fallback.
            new Fault("UNCLASSIFIED", Orchestrator.GENERIC, "legacy_batch", "run",
                    "process exited with status {num}"),
            new Fault("UNCLASSIFIED", Orchestrator.AIRFLOW, "geo_lookup", "geocode",
                    "task received SIGTERM, worker heartbeat lost at {ts}"),
            new Fault("UNCLASSIFIED", Orchestrator.ADF, "vendor_ingest", "flatten",
                    "ErrorCode=UserErrorInvalidPayload, activity run {uuid}"),
            // A run-specific token made of letters, which the normaliser cannot recognise: it should NOT collapse.
            new Fault("UNCLASSIFIED", Orchestrator.GENERIC, "adhoc_export", "write_tmp",
                    "could not finalise temporary object {word}"));

    private final Fingerprinter fingerprinter = new Fingerprinter();
    private final LogRedactor redactor = new LogRedactor();

    @Test
    void replayCollapsesRepeatsWithoutMergingDifferentFaults() throws IOException {
        var events = generate();
        assertThat(events).hasSize(EVENTS).isEqualTo(generate());
        assertDataSetMatches(events);

        var faultByFingerprint = new HashMap<String, Integer>();
        var faultsSeen = new HashSet<Integer>();
        var collapsible = new HashSet<String>();
        for (var i = 0; i < events.size(); i++) {
            var columns = events.get(i).split("\t", -1);
            var fault = Integer.parseInt(columns[1]);
            var failure = new NormalisedFailure(Orchestrator.valueOf(columns[2]), columns[3], columns[4],
                    "run-" + i, 1, Instant.parse("2026-12-01T00:00:00Z"), redactor.redact(columns[6]), null);
            var fingerprint = fingerprinter.fingerprint(failure);
            var earlier = faultByFingerprint.put(fingerprint, fault);
            assertThat(earlier == null || earlier == fault).as("two faults share one fingerprint").isTrue();
            faultsSeen.add(fault);
            if (!FAULTS.get(fault).message().contains("{word}")) {
                collapsible.add(fingerprint);
            }
        }
        // Every fault whose variation is numbers, ids or timestamps ends up as exactly one fingerprint.
        var expected = faultsSeen.stream().filter(f -> !FAULTS.get(f).message().contains("{word}")).count();
        assertThat((long) collapsible.size()).isEqualTo(expected);

        var incidents = faultByFingerprint.size();
        var reduction = 100.0 * (EVENTS - incidents) / EVENTS;
        assertThat(reduction).as("target of outcome O1 on this workload").isGreaterThanOrEqualTo(80.0);
        writeSection("fingerprint", String.format(Locale.ROOT, """
                | Measure | Value |
                |---|---|
                | Random seed | %d |
                | Events replayed (SYNTHETIC) | %d |
                | Distinct underlying faults in the sample | %d |
                | Distinct fingerprints (incidents that would be opened) | %d |
                | Fingerprints from the %d faults with only numeric, id or time variation | %d |
                | Different faults merged into one fingerprint | 0 |
                | Duplicate-alert reduction | %.1f %% |
                """, SEED, EVENTS, faultsSeen.size(), incidents, expected, collapsible.size(), reduction));
    }

    /** One line per event: sequence, fault, orchestrator, pipeline, task, label, message. */
    private static List<String> generate() {
        var random = new Random(SEED);
        var lines = new ArrayList<String>();
        for (var i = 0; i < EVENTS; i++) {
            var index = random.nextInt(FAULTS.size());
            var fault = FAULTS.get(index);
            var matcher = PLACEHOLDER.matcher(fault.message());
            var message = matcher.replaceAll(found -> value(found.group(1), random));
            lines.add(String.join("\t", Integer.toString(i), Integer.toString(index), fault.orchestrator().name(),
                    fault.pipeline(), fault.task(), fault.label(), message));
        }
        return lines;
    }

    private static String value(String kind, Random random) {
        return switch (kind) {
            case "uuid" -> new UUID(random.nextLong(), random.nextLong()).toString();
            case "ts" -> Instant.ofEpochSecond(1_790_000_000L + random.nextInt(5_000_000)).toString();
            case "num" -> Integer.toString(1 + random.nextInt(9_000));
            case "hex" -> "0x" + String.format("%08x", random.nextInt());
            default -> random.ints(6, 'g', 'z' + 1)
                    .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
        };
    }

    private static void assertDataSetMatches(List<String> events) throws IOException {
        var content = String.join("\n", events) + "\n";
        if (Files.notExists(DATA)) {
            Files.createDirectories(DATA.getParent());
            Files.writeString(DATA, content, StandardCharsets.UTF_8);
        }
        assertThat(Files.readString(DATA, StandardCharsets.UTF_8).replace("\r\n", "\n"))
                .as("the committed data set differs from the seeded generator; delete it and run this test again")
                .isEqualTo(content);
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
