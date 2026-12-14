package com.snowflake.demo.pta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.logging.Level;

/**
 * PTA Cortex Agent REST demo.
 *
 *   java -jar target/pta-agent-client.jar all      # single-turn + multi-turn ground truth (default)
 *   java -jar target/pta-agent-client.jar single
 *   java -jar target/pta-agent-client.jar multi
 *   java -jar target/pta-agent-client.jar ask "What is the MTA under the Barclays CSA?"
 *   java -jar target/pta-agent-client.jar chat     # interactive multi-turn session on a thread
 */
public class Main {
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private final AppConfig cfg;
    private final AgentClient client;
    private final Path runDir;
    private final ArrayNode results = JSON.createArrayNode();
    private final StringBuilder report = new StringBuilder();
    private int total, passed, empty;

    Main(AppConfig cfg) throws Exception {
        this.cfg = cfg;
        this.client = new AgentClient(cfg);
        this.runDir = cfg.resultsDir().resolve("run_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")));
        AgentLogger.init(runDir, Level.parse(cfg.logLevel()), cfg.traceDeltas());
        AgentLogger.LOG.info(() -> String.format("START agent=%s.%s.%s url=%s stream=%s timeout_s=%d read_deadline_s=%d "
                        + "max_retries=%d retry_empty=%s client=%s log_level=%s", cfg.database(), cfg.schema(), cfg.agent(),
                cfg.accountUrl(), cfg.stream(), cfg.timeoutSeconds(), cfg.streamReadTimeoutSeconds(), cfg.maxRetries(),
                cfg.retryEmpty(), cfg.clientId(), cfg.logLevel()));
    }

    public static void main(String[] args) throws Exception {
        AppConfig cfg = AppConfig.fromEnv();
        Main app = new Main(cfg);
        String mode = args.length > 0 ? args[0] : "all";
        System.out.printf("Agent %s.%s.%s @ %s (stream=%s, read deadline=%ss, logs=%s)%n",
                cfg.database(), cfg.schema(), cfg.agent(), cfg.accountUrl(), cfg.stream(),
                cfg.streamReadTimeoutSeconds(), app.runDir.toAbsolutePath());
        switch (mode) {
            case "ask" -> app.ask(String.join(" ", List.of(args).subList(1, args.length)));
            case "chat" -> app.chat();
            default -> {
                JsonNode gt = new ObjectMapper().readTree(cfg.groundTruth().toFile());
                if (!mode.equals("multi")) app.runSingleTurn(gt.path("single_turn"));
                if (!mode.equals("single")) app.runMultiTurn(gt.path("multi_turn"));
                app.writeReport();
            }
        }
    }

    // ------------------------------------------------------------------ ground truth runs

    void runSingleTurn(JsonNode cases) throws Exception {
        section("Single-turn ground truth");
        for (JsonNode c : cases) {
            AgentResponse r = client.run(c.path("question").asText(), null, 0);
            record(c.path("id").asText(), null, 1, c, r);
        }
    }

    void runMultiTurn(JsonNode conversations) throws Exception {
        section("Multi-turn conversations (server-side threads)");
        for (JsonNode conv : conversations) {
            String convId = conv.path("id").asText();
            long threadId = client.createThread("pta_java_demo");
            report.append("\n**").append(convId).append("** - ").append(conv.path("description").asText())
                    .append(" (thread_id=").append(threadId).append(")\n\n");
            System.out.printf("%n%s thread_id=%d - %s%n", convId, threadId, conv.path("description").asText());

            long parent = 0;                                         // 0 for the first message of a thread
            int turnNo = 0;
            for (JsonNode turn : conv.path("turns")) {
                turnNo++;
                AgentResponse r = client.run(turn.path("question").asText(), threadId, parent);
                record(convId + "-T" + turnNo, threadId, turnNo, turn, r);
                if (r.assistantMessageId != null) parent = r.assistantMessageId;  // chain to the ASSISTANT msg
                else System.out.println("   ! no assistant message_id - turn not stored; continuing from parent " + parent);
            }
        }
    }

    private void record(String id, Long threadId, int turn, JsonNode expected, AgentResponse r) throws Exception {
        List<List<String>> missing = Evaluator.missing(r.text, expected.path("expected_all"));
        boolean ok = !r.isEmpty() && missing.isEmpty();
        boolean cites = Evaluator.citesAgreement(r.text, expected.path("expected_agreement_id").asText(null));
        total++;
        if (ok) passed++;
        if (r.isEmpty()) {
            empty++;
            Files.createDirectories(runDir);
            Files.writeString(runDir.resolve("empty_" + id + ".sse.txt"), r.rawEvents.toString());
        }

        System.out.printf("  %-4s %-10s %6dms src=%-14s attempts=%d%s%n", ok ? "PASS" : "FAIL", id, r.latencyMs,
                r.textSource, r.attempts, r.isEmpty() ? "  EMPTY: " + r.emptyReason()
                        : missing.isEmpty() ? "" : "  missing=" + missing);
        if (!ok) System.out.printf("       corr=%s request_id=%s run_id=%s%n", r.correlationId, r.requestId, r.runId);
        System.out.println("       Q: " + expected.path("question").asText());
        System.out.println("       A: " + oneLine(r.text, 220));

        ObjectNode n = results.addObject();
        n.put("id", id).put("turn", turn).put("question", expected.path("question").asText());
        if (threadId != null) n.put("thread_id", threadId);
        n.put("pass", ok).put("empty", r.isEmpty()).put("empty_reason", r.emptyReason())
                .put("cites_expected_agreement", cites).put("http_status", r.httpStatus)
                .put("request_id", r.requestId).put("correlation_id", r.correlationId).put("run_id", r.runId)
                .put("error_code", r.errorCode).put("run_status", r.runStatus)
                .put("text_source", r.textSource.name()).put("saw_done", r.sawDone)
                .put("consistency_warning", r.consistencyWarning())
                .put("latency_ms", r.latencyMs).put("time_to_first_text_ms", r.timeToFirstTextMs)
                .put("max_gap_ms", r.maxGapMs).put("attempts", r.attempts)
                .put("assistant_message_id", r.assistantMessageId).put("answer", r.text);
        n.set("missing", JSON.valueToTree(missing));
        n.set("errors", JSON.valueToTree(r.errors));
        n.set("warnings", JSON.valueToTree(r.warnings));
        n.set("citations", JSON.valueToTree(r.citations));
        n.set("tool_calls", JSON.valueToTree(r.toolCalls));
        n.set("tool_results", JSON.valueToTree(r.toolResults));
        n.set("retry_log", JSON.valueToTree(r.retryLog));
        n.set("event_counts", JSON.valueToTree(r.eventCounts));

        report.append("| ").append(id).append(" | ").append(ok ? "PASS" : "FAIL").append(" | ")
                .append(md(expected.path("question").asText())).append(" | ").append(md(oneLine(r.text, 300)))
                .append(" | ").append(r.latencyMs).append(" | ").append(r.textSource).append(" |\n");
    }

    private void section(String title) {
        System.out.println("\n== " + title + " ==");
        report.append("\n## ").append(title).append("\n\n| ID | Result | Question | Answer | Latency ms | Text source |\n|---|---|---|---|---|---|\n");
    }

    void writeReport() throws Exception {
        Files.createDirectories(runDir);
        ObjectNode summary = JSON.createObjectNode().put("total", total).put("passed", passed).put("empty", empty)
                .put("accuracy", total == 0 ? 0 : (double) passed / total).put("stream", cfg.stream());
        ObjectNode doc = JSON.createObjectNode();
        doc.set("summary", summary);
        doc.set("results", results);
        Files.writeString(runDir.resolve("results.json"), JSON.writeValueAsString(doc));
        String header = "# PTA Agent ground-truth run - " + LocalDateTime.now() + "\n\nAgent: `" + cfg.database() + "."
                + cfg.schema() + "." + cfg.agent() + "` | stream=" + cfg.stream() + "\n\n**Passed " + passed + "/" + total
                + "**, empty responses: " + empty + "\n";
        Files.writeString(runDir.resolve("report.md"), header + report);
        System.out.printf("%nPassed %d/%d, empty=%d. Results: %s%n", passed, total, empty, runDir.toAbsolutePath());
    }

    // ------------------------------------------------------------------ ad hoc

    void ask(String q) throws Exception {
        AgentResponse r = client.run(q, null, 0);
        System.out.println(r.isEmpty() ? "EMPTY: " + r.emptyReason() : r.text);
        if (!r.citations.isEmpty()) System.out.println("Citations: " + r.citations);
    }

    void chat() throws Exception {
        long threadId = client.createThread("pta_java_chat");
        long parent = 0;
        System.out.println("thread_id=" + threadId + " - type a question, blank line to exit");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String q;
        while ((q = prompt(in)) != null && !q.isBlank()) {
            AgentResponse r = client.run(q, threadId, parent);
            if (r.assistantMessageId != null) parent = r.assistantMessageId;
            System.out.println(r.isEmpty() ? "EMPTY: " + r.emptyReason() : r.text);
        }
    }

    private static String prompt(BufferedReader in) throws Exception {
        System.out.print("\n> ");
        return in.readLine();
    }

    private static String oneLine(String s, int max) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        return t.length() > max ? t.substring(0, max) + "..." : t;
    }

    private static String md(String s) {
        return s.replace("|", "\\|");
    }
}
