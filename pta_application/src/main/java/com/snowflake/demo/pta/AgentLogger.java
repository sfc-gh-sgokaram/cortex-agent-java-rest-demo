package com.snowflake.demo.pta;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.logging.ConsoleHandler;
import java.util.logging.FileHandler;
import java.util.logging.Formatter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Logging for the agent client, using java.util.logging (no extra dependencies).
 *
 *   console          INFO  - one line per request/response summary
 *   agent.log        FINE+ - request, headers, every non-delta event, retries, diagnostics (PTA_LOG_LEVEL)
 *   trace.jsonl      every SSE event as one JSON line: correlation id, seq, elapsed/gap ms, type, bytes, key fields
 *
 * Secrets: the Authorization header is never logged. Question/answer text is logged in full only at FINE.
 */
public final class AgentLogger {
    public static final Logger LOG = Logger.getLogger("pta.agent");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault());
    private static BufferedWriter trace;
    private static boolean traceDeltas;

    private AgentLogger() {}

    public static synchronized void init(Path logDir, Level fileLevel, boolean includeDeltas) throws IOException {
        Files.createDirectories(logDir);
        LOG.setUseParentHandlers(false);
        LOG.setLevel(fileLevel.intValue() < Level.INFO.intValue() ? fileLevel : Level.INFO);
        for (var h : LOG.getHandlers()) LOG.removeHandler(h);

        Formatter fmt = new Formatter() {
            @Override
            public String format(LogRecord r) {
                return TS.format(Instant.ofEpochMilli(r.getMillis())) + " " + String.format("%-7s", r.getLevel())
                        + " " + formatMessage(r) + System.lineSeparator();
            }
        };
        ConsoleHandler console = new ConsoleHandler();
        console.setLevel(Level.WARNING);                  // Main prints the per-case progress lines itself
        console.setFormatter(fmt);
        LOG.addHandler(console);

        FileHandler file = new FileHandler(logDir.resolve("agent.log").toString(), true);
        file.setLevel(fileLevel);
        file.setFormatter(fmt);
        file.setEncoding("UTF-8");
        LOG.addHandler(file);

        trace = Files.newBufferedWriter(logDir.resolve("trace.jsonl"), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        traceDeltas = includeDeltas;
    }

    public static ObjectNode traceNode(String correlationId, String kind) {
        ObjectNode n = JSON.createObjectNode();
        n.put("ts", Instant.now().toString()).put("correlation_id", correlationId).put("kind", kind);
        return n;
    }

    /** Writes one trace line. Delta events are skipped unless PTA_TRACE_DELTAS=true (they are high volume). */
    public static synchronized void trace(ObjectNode n) {
        if (trace == null) return;
        if (!traceDeltas && n.path("event").asText("").endsWith(".delta")) return;
        try {
            trace.write(n.toString());
            trace.newLine();
            trace.flush();
        } catch (IOException e) {
            LOG.warning("trace write failed: " + e.getMessage());
        }
    }

    public static String abbreviate(String s, int max) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > max ? t.substring(0, max) + "...(" + t.length() + " chars)" : t;
    }
}
