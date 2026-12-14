package com.snowflake.demo.pta;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Result of one agent:run call plus the diagnostics needed to explain an "empty" answer.
 *
 * textSource records where the answer text came from, in order of preference:
 *   FINAL_RESPONSE  - the aggregated "response" event (authoritative)
 *   TEXT_EVENTS     - "response.text" content-block events
 *   DELTAS          - concatenated "response.text.delta" tokens
 *   NONE            - no answer text at all
 */
public class AgentResponse {
    public enum TextSource { FINAL_RESPONSE, TEXT_EVENTS, DELTAS, NONE }

    public String correlationId;           // client-generated, also sent as client_metadata
    public int httpStatus;
    public String requestId;               // x-snowflake-request-id header or request_id from error body/event
    public String errorCode;               // Snowflake error code (decide on HTTP status + code, never on message)
    public String runId;
    public Boolean shouldRetryHeader;      // x-should-retry
    public Long retryAfterMs;              // retry-after-ms, else Retry-After (seconds)
    public String text = "";
    public TextSource textSource = TextSource.NONE;
    public String runStatus;               // completed | cancelled | timed_out | null
    public Long threadId;
    public Long userMessageId;
    public Long assistantMessageId;
    public boolean sawDone;                // "done" event received -> stream not truncated
    public boolean sawFinalResponse;
    public final List<String> errors = new ArrayList<>();
    public final List<String> warnings = new ArrayList<>();
    public final List<String> citations = new ArrayList<>();
    public final List<String> statusTrail = new ArrayList<>();
    public final Map<String, Integer> eventCounts = new LinkedHashMap<>();
    public final List<String> toolCalls = new ArrayList<>();   // name(type) per response.tool_use
    public final List<String> toolResults = new ArrayList<>(); // name: status, result count
    public final StringBuilder rawEvents = new StringBuilder();
    public String usage;                   // response.metadata.usage (tokens)
    public int deltaChars, textEventChars, finalChars;
    public long timeToHeadersMs = -1, timeToFirstEventMs = -1, timeToFirstTextMs = -1, maxGapMs;
    public boolean readDeadlineExceeded;
    public long latencyMs;
    public int attempts = 1;
    public final List<String> retryLog = new ArrayList<>();

    public boolean isEmpty() {
        return text == null || text.isBlank();
    }

    /** Human-readable explanation when the answer is empty. */
    public String emptyReason() {
        if (!isEmpty()) return null;
        if (httpStatus != 200) return "HTTP " + httpStatus + (errors.isEmpty() ? "" : ": " + errors);
        if (!errors.isEmpty()) return "Agent error event: " + errors;
        if (readDeadlineExceeded) return "Stream read deadline exceeded (no chunk for " + maxGapMs + " ms)";
        if (!sawDone) return "Stream ended before 'done' event (connection closed / client timeout)";
        if ("timed_out".equals(runStatus)) return "Run exceeded orchestration budget (status=timed_out)";
        if ("cancelled".equals(runStatus)) return "Run was cancelled";
        if (!sawFinalResponse) return "No 'response' event received";
        if (!toolResults.isEmpty() && toolResults.stream().allMatch(t -> t.endsWith("results=0")))
            return "Search tool returned no results and the agent produced no text";
        return "Agent returned no text content (status=" + runStatus + ", events=" + eventCounts + ")";
    }

    /**
     * Flags responses that look fine here but would be empty for a client that only reads one event type,
     * e.g. deltas arrived but the final response carried no text (or the reverse).
     */
    public String consistencyWarning() {
        if (finalChars == 0 && deltaChars > 0) return "final 'response' had no text but deltas had " + deltaChars + " chars";
        if (finalChars > 0 && deltaChars == 0 && textEventChars == 0) return "text only present in final 'response' (delta-only clients would show nothing)";
        return null;
    }
}
