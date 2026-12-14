package com.snowflake.demo.pta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static com.snowflake.demo.pta.AgentLogger.LOG;
import static com.snowflake.demo.pta.AgentLogger.abbreviate;

/**
 * Minimal, dependency-light client for the Cortex Agents REST API.
 *
 *   POST /api/v2/cortex/threads                                     -> create a conversation thread
 *   POST /api/v2/databases/{db}/schemas/{schema}/agents/{name}:run  -> run the agent (SSE or JSON)
 *
 * Response handling follows the Cortex Agents Run API docs and the Cortex Agent SDK reference:
 *   - The "response" event is the authoritative final answer; deltas are for display only.
 *   - Unknown event types are tolerated.
 *   - Errors before the stream starts are HTTP errors with {message, code, request_id}; errors after it starts
 *     arrive as an "error" event on an HTTP 200 stream. Decide on HTTP status + code, never on message text.
 *   - "done" (data = literal [DONE]) ends every run; a stream that closes without it was interrupted.
 *   - With threads, the next parent_message_id is the ASSISTANT message_id from "metadata"/response.metadata.
 *     If it is missing the turn failed: continue from the last successful assistant message (Threads docs).
 *   - Retries (SDK policy): 408/409/429/5xx, honour x-should-retry, retry-after-ms, Retry-After (<= 60 s),
 *     exponential backoff 0.5 s x2 capped at 8 s with up to 25% jitter. Mid-stream failures are not replayed.
 *   - Stream read deadline: max gap between chunks (SDK default 10 min), not a total-duration limit.
 */
public class AgentClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sse-read-deadline");
        t.setDaemon(true);
        return t;
    });

    private final AppConfig cfg;
    private final HttpClient http;

    public AgentClient(AppConfig cfg) {
        this.cfg = cfg;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    // ------------------------------------------------------------------ threads

    public long createThread(String originApp) throws IOException, InterruptedException {
        ObjectNode body = JSON.createObjectNode().put("origin_application", originApp);
        HttpResponse<String> r = http.send(baseRequest("/api/v2/cortex/threads")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                HttpResponse.BodyHandlers.ofString());
        String reqId = r.headers().firstValue("x-snowflake-request-id").orElse("-");
        if (r.statusCode() != 200) {
            LOG.severe(() -> "createThread HTTP " + r.statusCode() + " request_id=" + reqId + " body=" + r.body());
            throw new IOException("createThread HTTP " + r.statusCode() + ": " + r.body());
        }
        JsonNode n = JSON.readTree(r.body());
        // Some versions return the thread id as a bare number/string, others as an object
        long id = n.isObject() ? n.get("thread_id").asLong() : n.asLong();
        LOG.info(() -> "THREAD created thread_id=" + id + " origin_application=" + originApp + " request_id=" + reqId);
        return id;
    }

    // ------------------------------------------------------------------ run

    /**
     * Runs the agent. Pass threadId=null for stateless calls; with a thread, parentMessageId is 0 for the
     * first turn and the last successful assistantMessageId afterwards.
     */
    public AgentResponse run(String question, Long threadId, long parentMessageId) throws InterruptedException {
        String correlationId = UUID.randomUUID().toString();
        AgentResponse last = null;
        int maxAttempts = cfg.maxRetries() + 1;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            AgentResponse r = runOnce(question, threadId, parentMessageId, correlationId, attempt);
            if (last != null) r.retryLog.addAll(last.retryLog);
            r.attempts = attempt;
            last = r;

            Long delayMs = retryDelayMs(r, attempt);
            if (delayMs == null || attempt == maxAttempts) break;
            String why = r.httpStatus == 200 ? "empty answer (" + r.emptyReason() + ")" : "HTTP " + r.httpStatus
                    + (r.errorCode == null ? "" : " code=" + r.errorCode);
            // Threads docs: a failed turn is ignored; re-sending with the same parent (last successful assistant
            // message) continues the conversation from there.
            String msg = String.format("RETRY corr=%s attempt=%d/%d reason=%s request_id=%s wait=%dms parent_message_id=%d",
                    correlationId, attempt, maxAttempts, why, r.requestId, delayMs, parentMessageId);
            r.retryLog.add(msg);
            LOG.warning(msg);
            Thread.sleep(delayMs);
        }
        logSummary(last, question, threadId, parentMessageId);
        return last;
    }

    /** Returns the delay before the next attempt, or null when the response must not be retried. */
    private Long retryDelayMs(AgentResponse r, int attempt) {
        boolean retryable;
        if (r.shouldRetryHeader != null) {
            retryable = r.shouldRetryHeader;                                  // x-should-retry overrides status
        } else if (r.httpStatus == 408 || r.httpStatus == 409 || r.httpStatus == 429 || r.httpStatus >= 500) {
            retryable = true;
        } else if (r.httpStatus == 0) {
            retryable = r.eventCounts.isEmpty();                              // only pre-response connect failures
        } else if (r.httpStatus == 200 && r.isEmpty()) {
            retryable = cfg.retryEmpty();
        } else {
            retryable = false;                                                // 400/401/403/404/... are permanent
        }
        if (!retryable) return null;
        if (r.retryAfterMs != null && r.retryAfterMs <= 60_000) return r.retryAfterMs;
        long base = Math.min(8_000L, (long) (500 * Math.pow(2, attempt - 1)));
        return (long) (base * (1 - ThreadLocalRandom.current().nextDouble(0.25)));
    }

    private AgentResponse runOnce(String question, Long threadId, long parentMessageId, String correlationId, int attempt) {
        AgentResponse out = new AgentResponse();
        out.correlationId = correlationId;
        long t0 = System.currentTimeMillis();
        try {
            ObjectNode body = JSON.createObjectNode();
            if (threadId != null) {
                body.put("thread_id", threadId);
                body.put("parent_message_id", parentMessageId);
            }
            ArrayNode messages = body.putArray("messages");
            ObjectNode msg = messages.addObject().put("role", "user");
            msg.putArray("content").addObject().put("type", "text").put("text", question);
            body.put("stream", cfg.stream());
            // Recorded on the CORTEX_AGENT_REQUEST event in AI Observability (not sent to the model, <= 4 KB)
            body.putObject("client_metadata").put("client", cfg.clientId()).put("correlation_id", correlationId)
                    .put("attempt", attempt);

            String path = String.format("/api/v2/databases/%s/schemas/%s/agents/%s:run",
                    cfg.database(), cfg.schema(), cfg.agent());
            LOG.fine(() -> String.format("REQUEST corr=%s attempt=%d POST %s thread_id=%s parent_message_id=%d stream=%s q=\"%s\"",
                    correlationId, attempt, path, threadId, parentMessageId, cfg.stream(), abbreviate(question, 500)));
            LOG.finest(() -> "REQUEST BODY corr=" + correlationId + " " + body);
            AgentLogger.trace(AgentLogger.traceNode(correlationId, "request").put("attempt", attempt)
                    .put("path", path).put("thread_id", threadId).put("parent_message_id", parentMessageId)
                    .put("stream", cfg.stream()).put("question", question));

            HttpRequest req = baseRequest(path)
                    .header("Accept", cfg.stream() ? "text/event-stream" : "application/json")
                    // Total request deadline; the per-chunk read deadline is enforced by the watchdog below
                    .timeout(Duration.ofSeconds(cfg.timeoutSeconds()))
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();

            HttpResponse<InputStream> r = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            out.timeToHeadersMs = System.currentTimeMillis() - t0;
            out.httpStatus = r.statusCode();
            readHeaders(r.headers(), out);
            LOG.fine(() -> String.format("RESPONSE corr=%s http=%d request_id=%s content-type=%s headers_ms=%d",
                    correlationId, out.httpStatus, out.requestId,
                    r.headers().firstValue("content-type").orElse("-"), out.timeToHeadersMs));

            try (InputStream in = r.body()) {
                if (out.httpStatus != 200) {
                    readHttpError(new String(in.readAllBytes(), StandardCharsets.UTF_8), out);
                } else if (cfg.stream()) {
                    parseSse(in, out, t0);
                } else {
                    String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    out.rawEvents.append(raw);
                    out.sawDone = true;
                    applyFinalResponse(JSON.readTree(raw), out);
                    out.finalChars = out.text.length();
                }
            }
        } catch (Exception e) {
            String err = (out.readDeadlineExceeded ? "ReadDeadlineExceeded: " : "") + e.getClass().getSimpleName()
                    + ": " + e.getMessage();
            out.errors.add(err);
            LOG.severe("TRANSPORT corr=" + correlationId + " attempt=" + attempt + " " + err);
        }
        out.latencyMs = System.currentTimeMillis() - t0;
        return out;
    }

    private void readHeaders(HttpHeaders h, AgentResponse out) {
        out.requestId = h.firstValue("x-snowflake-request-id").orElse(null);
        h.firstValue("x-should-retry").ifPresent(v -> out.shouldRetryHeader = Boolean.parseBoolean(v));
        h.firstValue("retry-after-ms").ifPresentOrElse(v -> out.retryAfterMs = parseLong(v, 1),
                () -> h.firstValue("retry-after").ifPresent(v -> out.retryAfterMs = parseLong(v, 1000)));
    }

    /** Pre-stream errors: HTTP status + JSON body {message, code, request_id}. */
    private void readHttpError(String body, AgentResponse out) {
        try {
            JsonNode n = JSON.readTree(body);
            out.errorCode = n.path("code").asText(null);
            if (n.hasNonNull("request_id")) out.requestId = n.get("request_id").asText();
            out.errors.add("HTTP " + out.httpStatus + " code=" + out.errorCode + " " + n.path("message").asText(body));
        } catch (Exception e) {
            out.errors.add("HTTP " + out.httpStatus + " " + body);
        }
        LOG.severe(() -> String.format("HTTP_ERROR corr=%s http=%d code=%s request_id=%s body=%s",
                out.correlationId, out.httpStatus, out.errorCode, out.requestId, abbreviate(body, 2000)));
        AgentLogger.trace(AgentLogger.traceNode(out.correlationId, "http_error").put("http_status", out.httpStatus)
                .put("code", out.errorCode).put("request_id", out.requestId).put("body", body));
    }

    // ------------------------------------------------------------------ SSE parsing

    private void parseSse(InputStream in, AgentResponse out, long t0) throws IOException {
        StringBuilder deltas = new StringBuilder();
        Map<Integer, String> textBlocks = new TreeMap<>();
        String event = null;
        StringBuilder data = new StringBuilder();
        AtomicLong lastChunk = new AtomicLong(System.currentTimeMillis());
        long deadlineMs = cfg.streamReadTimeoutSeconds() * 1000L;

        // Read deadline = max gap between chunks. Closing the stream unblocks readLine().
        ScheduledFuture<?> watchdog = WATCHDOG.scheduleAtFixedRate(() -> {
            if (System.currentTimeMillis() - lastChunk.get() > deadlineMs) {
                out.readDeadlineExceeded = true;
                try { in.close(); } catch (IOException ignored) { }
            }
        }, 1, 1, TimeUnit.SECONDS);

        EventCtx ctx = new EventCtx(out, deltas, textBlocks, t0);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                long now = System.currentTimeMillis();
                out.maxGapMs = Math.max(out.maxGapMs, now - lastChunk.get());
                lastChunk.set(now);
                if (line.isEmpty()) {                       // blank line = end of one SSE event
                    if (event != null || data.length() > 0) {
                        handleEvent(event == null ? "message" : event, data.toString(), ctx);
                    }
                    event = null;
                    data.setLength(0);
                } else if (line.startsWith("event:")) {
                    event = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    if (data.length() > 0) data.append('\n');  // multi-line data payloads
                    data.append(line.substring(5).startsWith(" ") ? line.substring(6) : line.substring(5));
                }                                            // ignore "id:", "retry:", ":" comments
            }
            if (event != null || data.length() > 0) {
                handleEvent(event == null ? "message" : event, data.toString(), ctx);
            }
        } finally {
            watchdog.cancel(false);
        }

        out.deltaChars = deltas.length();
        out.textEventChars = textBlocks.values().stream().mapToInt(String::length).sum();
        out.finalChars = out.textSource == AgentResponse.TextSource.FINAL_RESPONSE ? out.text.length() : 0;

        // Fallbacks when the final "response" event carried no text
        if (out.isEmpty() && !textBlocks.isEmpty()) {
            out.text = String.join("\n", textBlocks.values());
            out.textSource = AgentResponse.TextSource.TEXT_EVENTS;
        }
        if (out.isEmpty() && deltas.length() > 0) {
            out.text = deltas.toString();
            out.textSource = AgentResponse.TextSource.DELTAS;
        }
    }

    /** Per-stream state used while handling events. */
    private static final class EventCtx {
        final AgentResponse out;
        final StringBuilder deltas;
        final Map<Integer, String> textBlocks;
        final long t0;
        long lastEventAt;
        int seq;

        EventCtx(AgentResponse out, StringBuilder deltas, Map<Integer, String> textBlocks, long t0) {
            this.out = out;
            this.deltas = deltas;
            this.textBlocks = textBlocks;
            this.t0 = t0;
            this.lastEventAt = t0;
        }
    }

    private void handleEvent(String event, String data, EventCtx ctx) throws IOException {
        AgentResponse out = ctx.out;
        long now = System.currentTimeMillis();
        long elapsed = now - ctx.t0;
        long gap = now - ctx.lastEventAt;
        ctx.lastEventAt = now;
        ctx.seq++;
        if (out.timeToFirstEventMs < 0) out.timeToFirstEventMs = elapsed;
        out.eventCounts.merge(event, 1, Integer::sum);

        ObjectNode tr = AgentLogger.traceNode(out.correlationId, "event").put("seq", ctx.seq).put("event", event)
                .put("elapsed_ms", elapsed).put("gap_ms", gap).put("bytes", data.length());
        String detail = "";

        if (!event.endsWith(".delta")) {
            out.rawEvents.append("event: ").append(event).append('\n')
                    .append("data: ").append(data.length() > 4000 ? data.substring(0, 4000) + "..." : data)
                    .append("\n\n");
        }
        if ("done".equals(event) || "[DONE]".equals(data.trim())) {   // data is the literal [DONE], not JSON
            out.sawDone = true;
            finishEvent(tr, event, ctx, "");
            return;
        }
        JsonNode n;
        try {
            n = JSON.readTree(data);
        } catch (Exception e) {
            tr.put("parse_error", e.getMessage());
            LOG.warning(() -> "UNPARSEABLE corr=" + out.correlationId + " event=" + event + " data=" + abbreviate(data, 500));
            AgentLogger.trace(tr);
            return;                                                   // tolerate unknown/non-JSON events
        }
        switch (event) {
            case "response.text.delta" -> {
                if (out.timeToFirstTextMs < 0) out.timeToFirstTextMs = elapsed;
                ctx.deltas.append(n.path("text").asText(""));
                tr.put("content_index", n.path("content_index").asInt());
            }
            case "response.thinking.delta" -> tr.put("content_index", n.path("content_index").asInt());
            case "response.text" -> {
                String t = n.path("text").asText("");
                ctx.textBlocks.put(n.path("content_index").asInt(), t);
                int ann = n.path("annotations").size();
                tr.put("content_index", n.path("content_index").asInt()).put("text_chars", t.length()).put("annotations", ann);
                detail = "content_index=" + n.path("content_index").asInt() + " chars=" + t.length() + " annotations=" + ann;
            }
            case "response.thinking" -> detail = "chars=" + n.path("text").asText("").length();
            case "response.text.annotation" -> {
                JsonNode a = n.path("annotation");
                tr.put("content_index", n.path("content_index").asInt()).put("annotation_type", a.path("type").asText())
                        .put("doc_title", a.path("doc_title").asText(null)).put("doc_id", a.path("doc_id").asText(null));
                detail = a.path("type").asText() + " doc=" + a.path("doc_title").asText("-") + " [" + a.path("doc_id").asText("-") + "]";
            }
            case "response.status" -> {
                out.statusTrail.add(n.path("status").asText());
                tr.put("status", n.path("status").asText()).put("message", n.path("message").asText(""));
                detail = n.path("status").asText() + " \"" + n.path("message").asText("") + "\"";
            }
            case "response.tool_use" -> {
                String t = n.path("name").asText() + "(" + n.path("type").asText() + ")";
                out.toolCalls.add(t);
                tr.put("tool_use_id", n.path("tool_use_id").asText()).put("tool", t).set("input", n.path("input"));
                detail = t + " id=" + n.path("tool_use_id").asText() + " input=" + abbreviate(n.path("input").toString(), 400);
            }
            case "response.tool_result.status" -> {
                tr.put("tool_use_id", n.path("tool_use_id").asText()).put("status", n.path("status").asText());
                detail = n.path("tool_type").asText() + " " + n.path("status").asText() + " " + n.path("message").asText("");
            }
            case "response.tool_result" -> {
                int count = countResults(n.path("content"));
                String t = n.path("name").asText() + ": status=" + n.path("status").asText("-") + " results=" + count;
                out.toolResults.add(t);
                tr.put("tool_use_id", n.path("tool_use_id").asText()).put("tool", n.path("name").asText())
                        .put("status", n.path("status").asText(null)).put("result_count", count);
                detail = t;
            }
            case "response.warning" -> {
                out.warnings.add(n.toString());
                detail = n.toString();
            }
            case "error" -> {
                // Same fields as the HTTP error body; HTTP status is still 200 here
                out.errorCode = n.path("code").asText(null);
                if (n.hasNonNull("request_id")) out.requestId = n.get("request_id").asText();
                out.errors.add("code=" + out.errorCode + " " + n.path("message").asText(n.toString()));
                tr.put("code", out.errorCode).put("request_id", n.path("request_id").asText(null))
                        .put("message", n.path("message").asText(""));
                LOG.severe(() -> String.format("STREAM_ERROR corr=%s code=%s request_id=%s message=%s",
                        out.correlationId, out.errorCode, out.requestId, n.path("message").asText("")));
            }
            case "metadata" -> {
                JsonNode m = n.path("metadata");
                if ("user".equals(m.path("role").asText())) out.userMessageId = m.path("message_id").asLong();
                if ("assistant".equals(m.path("role").asText())) out.assistantMessageId = m.path("message_id").asLong();
                if (m.hasNonNull("run_id")) out.runId = m.get("run_id").asText();
                tr.put("role", m.path("role").asText()).put("message_id", m.path("message_id").asLong())
                        .put("run_id", m.path("run_id").asText(null));
                detail = "role=" + m.path("role").asText() + " message_id=" + m.path("message_id").asLong()
                        + " run_id=" + m.path("run_id").asText("-");
            }
            case "response" -> {
                applyFinalResponse(n, out);
                tr.put("status", out.runStatus).put("text_chars", out.textSource == AgentResponse.TextSource.FINAL_RESPONSE
                        ? out.text.length() : 0).put("content_items", n.path("content").size());
                detail = "status=" + out.runStatus + " content_types=" + contentTypes(n.path("content"))
                        + " text_chars=" + (out.textSource == AgentResponse.TextSource.FINAL_RESPONSE ? out.text.length() : 0);
            }
            default -> detail = "(unhandled event type, " + data.length() + " bytes)";
        }
        finishEvent(tr, event, ctx, detail);
    }

    private void finishEvent(ObjectNode tr, String event, EventCtx ctx, String detail) {
        AgentLogger.trace(tr);
        if (!event.endsWith(".delta")) {
            LOG.fine(() -> String.format("EVENT corr=%s #%d +%dms %-28s %s", ctx.out.correlationId, ctx.seq,
                    tr.path("elapsed_ms").asLong(), event, detail));
        } else {
            LOG.finest(() -> String.format("DELTA corr=%s #%d +%dms %s", ctx.out.correlationId, ctx.seq,
                    tr.path("elapsed_ms").asLong(), event));
        }
    }

    /** The "response" event (or non-streaming body) is the authoritative aggregation of the run. */
    private void applyFinalResponse(JsonNode n, AgentResponse out) {
        out.sawFinalResponse = true;
        out.runStatus = n.path("status").asText(null);
        StringBuilder sb = new StringBuilder();
        for (JsonNode item : n.path("content")) {                     // scan ALL items, not content[0]
            if ("text".equals(item.path("type").asText())) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(item.path("text").asText(""));
                for (JsonNode a : item.path("annotations")) {
                    String c = a.path("doc_title").asText("") + " [" + a.path("doc_id").asText("") + "]";
                    if (!out.citations.contains(c)) out.citations.add(c);
                }
            } else if ("tool_result".equals(item.path("type").asText()) && out.toolResults.isEmpty()) {
                JsonNode tr = item.path("tool_result");                // non-streaming: tool results only live here
                out.toolResults.add(tr.path("name").asText() + ": status=" + tr.path("status").asText("-")
                        + " results=" + countResults(tr.path("content")));
            }
        }
        if (sb.length() > 0) {
            out.text = sb.toString();
            out.textSource = AgentResponse.TextSource.FINAL_RESPONSE;
        }
        for (JsonNode w : n.path("warnings")) out.warnings.add(w.toString());
        JsonNode md = n.path("metadata");
        if (md.has("thread_id")) out.threadId = md.get("thread_id").asLong();
        if (md.hasNonNull("run_id")) out.runId = md.get("run_id").asText();
        if (md.has("assistant_message_id") && out.assistantMessageId == null)
            out.assistantMessageId = md.get("assistant_message_id").asLong();
        if (md.has("user_message_id") && out.userMessageId == null)
            out.userMessageId = md.get("user_message_id").asLong();
        if (md.has("usage")) out.usage = md.get("usage").toString();
    }

    // ------------------------------------------------------------------ logging helpers

    private void logSummary(AgentResponse r, String question, Long threadId, long parent) {
        String warn = r.consistencyWarning();
        String line = String.format(
                "SUMMARY corr=%s outcome=%s http=%d run_status=%s request_id=%s run_id=%s thread_id=%s parent=%d "
                        + "assistant_msg=%s attempts=%d latency_ms=%d headers_ms=%d first_event_ms=%d first_text_ms=%d "
                        + "max_gap_ms=%d done=%s final_response=%s text_source=%s chars(final/text/delta)=%d/%d/%d "
                        + "tools=%s tool_results=%s citations=%d warnings=%d errors=%s events=%s",
                r.correlationId, r.isEmpty() ? "EMPTY" : "OK", r.httpStatus, r.runStatus, r.requestId, r.runId,
                threadId, parent, r.assistantMessageId, r.attempts, r.latencyMs, r.timeToHeadersMs,
                r.timeToFirstEventMs, r.timeToFirstTextMs, r.maxGapMs, r.sawDone, r.sawFinalResponse, r.textSource,
                r.finalChars, r.textEventChars, r.deltaChars, r.toolCalls, r.toolResults, r.citations.size(),
                r.warnings.size(), r.errors, r.eventCounts);
        if (r.isEmpty()) {
            LOG.severe(line + " empty_reason=\"" + r.emptyReason() + "\"");
        } else {
            LOG.info(line);
        }
        if (warn != null) LOG.warning("CONSISTENCY corr=" + r.correlationId + " " + warn);
        if (threadId != null && r.assistantMessageId == null)
            LOG.warning("THREAD corr=" + r.correlationId + " no assistant message_id - turn not stored; next turn "
                    + "continues from parent_message_id=" + parent);
        if (r.usage != null) LOG.fine(() -> "USAGE corr=" + r.correlationId + " " + r.usage);
        LOG.fine(() -> "ANSWER corr=" + r.correlationId + " \"" + abbreviate(r.text, 2000) + "\"");

        ObjectNode s = AgentLogger.traceNode(r.correlationId, "summary").put("outcome", r.isEmpty() ? "EMPTY" : "OK")
                .put("empty_reason", r.emptyReason()).put("consistency_warning", warn)
                .put("http_status", r.httpStatus).put("run_status", r.runStatus).put("request_id", r.requestId)
                .put("run_id", r.runId).put("error_code", r.errorCode).put("attempts", r.attempts)
                .put("latency_ms", r.latencyMs).put("time_to_first_text_ms", r.timeToFirstTextMs)
                .put("max_gap_ms", r.maxGapMs).put("saw_done", r.sawDone).put("text_source", r.textSource.name())
                .put("final_chars", r.finalChars).put("text_event_chars", r.textEventChars).put("delta_chars", r.deltaChars)
                .put("thread_id", threadId).put("parent_message_id", parent).put("assistant_message_id", r.assistantMessageId)
                .put("question", question);
        s.set("errors", JSON.valueToTree(r.errors));
        s.set("tool_results", JSON.valueToTree(r.toolResults));
        s.set("event_counts", JSON.valueToTree(r.eventCounts));
        AgentLogger.trace(s);
    }

    /** Counts search hits in a tool result's content (cortex_search returns json.searchResults). */
    private static int countResults(JsonNode content) {
        int total = 0;
        boolean found = false;
        for (JsonNode c : content) {
            JsonNode j = c.path("json");
            for (String k : new String[]{"searchResults", "search_results", "results"}) {
                if (j.path(k).isArray()) {
                    total += j.path(k).size();
                    found = true;
                }
            }
        }
        return found ? total : -1;
    }

    private static String contentTypes(JsonNode content) {
        StringBuilder sb = new StringBuilder("[");
        for (JsonNode c : content) sb.append(sb.length() > 1 ? "," : "").append(c.path("type").asText());
        return sb.append(']').toString();
    }

    private static Long parseLong(String v, long multiplier) {
        try {
            return (long) (Double.parseDouble(v.trim()) * multiplier);
        } catch (NumberFormatException e) {
            return null;                                              // HTTP-date Retry-After: fall back to backoff
        }
    }

    private HttpRequest.Builder baseRequest(String path) {
        return HttpRequest.newBuilder(URI.create(cfg.accountUrl() + path))
                .header("Authorization", "Bearer " + cfg.pat())          // never logged
                .header("X-Snowflake-Authorization-Token-Type", "PROGRAMMATIC_ACCESS_TOKEN")
                .header("Content-Type", "application/json")
                .header("User-Agent", "pta-agent-client/1.1");
    }
}
