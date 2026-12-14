# PTA Cortex Agent – Java REST client

Calls `PTA.DOCS.COLLATERAL_AGREEMENT_AGENT` over the Cortex Agents REST API. Checks the answers against
`../setup/ground_truth/ground_truth.json`: 12 single-turn questions and 4 multi-turn conversations (12 turns).

## Build and run
```bash
mvn -q package
export SNOWFLAKE_ACCOUNT_URL=https://<account_identifier>.snowflakecomputing.com
# PAT: SNOWFLAKE_PAT=<token>  or  SNOWFLAKE_PAT_FILE (default ~/.snowflake/pta_pat.txt, created by setup/06_create_pat.py)
java -jar target/pta-agent-client.jar all        # single + multi-turn ground truth
java -jar target/pta-agent-client.jar multi
java -jar target/pta-agent-client.jar ask "What is the IM threshold with Goldman Sachs?"
java -jar target/pta-agent-client.jar chat       # interactive, server-side thread
./run_validation.sh                              # build + error-path check + full ground truth
```

| Env var | Default | Meaning |
| --- | --- | --- |
| `PTA_STREAM` | `true` | SSE streaming (`false` = single JSON response) |
| `PTA_TIMEOUT_SECONDS` | `900` | Total request deadline (REST requests time out at 15 min) |
| `PTA_STREAM_READ_TIMEOUT_SECONDS` | `600` | Maximum gap between chunks (SDK default 10 min); not a total-duration limit |
| `PTA_MAX_RETRIES` | `2` | Retries for 408/409/429/5xx (and empty answers if enabled) |
| `PTA_RETRY_EMPTY` | `true` | Re-send an empty/failed turn with the same parent (Threads troubleshooting) |
| `PTA_LOG_LEVEL` | `FINE` | `INFO` = summaries only, `FINE` = + every event, `FINEST` = + request bodies and deltas |
| `PTA_TRACE_DELTAS` | `false` | Include `*.delta` events in `trace.jsonl` |
| `PTA_CLIENT_ID` | `pta-java-demo` | Sent in `client_metadata` with a per-request correlation id |

## Logging (per run, in `results/run_<ts>/`)
| File | Contents |
| --- | --- |
| `agent.log` | `START` config, `REQUEST` (thread, parent, question), `RESPONSE` (HTTP status, request_id, time to headers), one `EVENT` line per SSE event (elapsed ms, status text, tool input, result counts, metadata ids), `RETRY`, `HTTP_ERROR` / `STREAM_ERROR` (code + request_id), `SUMMARY` (outcome, run_id, timings, chars per text source, tools, errors), `CONSISTENCY` / `THREAD` warnings, `USAGE`, `ANSWER` |
| `trace.jsonl` | One JSON line per request, event, error and summary, keyed by `correlation_id` (machine-readable timeline) |
| `results.json`, `report.md` | Ground-truth results plus the diagnostics above |
| `empty_<id>.sse.txt` | Raw SSE stream of any empty response |

Every request sends `client_metadata: {client, correlation_id, attempt}`. Snowflake records it on the `CORTEX_AGENT_REQUEST`
event in AI Observability, so a client log line can be joined to the Snowflake-side trace through the correlation id or request_id.
The PAT is never logged.

## Alignment with the official guidance
Sources: [Run API](https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-agents-run),
[Threads](https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-agents-threads), and the
[Cortex Agent SDK reference](https://docs.snowflake.com/en/user-guide/snowflake-cortex/cortex-agent-sdk/sdk-reference)
(Python and TypeScript only; there is no Java SDK).

| Guidance | Implementation |
| --- | --- |
| `response` is the authoritative final answer; deltas are for display | Main text source; `response.text` and deltas are fallbacks; `CONSISTENCY` warns on mismatches |
| Handle unknown event types | Logged as `unhandled`, never fatal |
| Pre-stream errors are HTTP errors with `{message, code, request_id}`; post-stream errors are an `error` event on HTTP 200 | Both parsed; decisions use HTTP status + `code`, never `message` |
| `done` (`[DONE]`, not JSON) ends every run; no `done` = interrupted | `saw_done`; reported as an empty reason |
| `metadata` order varies; next `parent_message_id` = assistant `message_id` | Matched on role, not position (message ids aren't monotonic) |
| Missing assistant metadata = failed turn; continue from the last successful assistant message | Parent isn't advanced; `THREAD` warning |
| SDK retries: 408/409/429/5xx, `x-should-retry`, `retry-after-ms`, `Retry-After` <= 60 s, 0.5 s x2 backoff capped at 8 s, <= 25% jitter | Same policy; 400/401/403/404 aren't retried |
| Streaming read deadline = gap between chunks | Watchdog closes the stream after `PTA_STREAM_READ_TIMEOUT_SECONDS` of silence |
| `status` values are open-ended; use `response` + `error` to judge success | Status trail logged only |

Not implemented: background runs, the Stream Agent Run reconnect endpoint (`starting_after`), and Cancel Agent Run.
Those require `background: true`. For runs longer than 15 minutes, use them.

## Why clients see "empty" responses (checklist for client applications)
1. **Reading only `response.text.delta`.** Use the final `response` event as the source of truth. Fall back to `response.text` and then to the deltas.
2. **Taking `content[0]`.** In this demo the answer is `content[2]`, after `tool_use` and `tool_result`. Scan every item where `type == "text"`.
3. **Ignoring the `error` event.** The HTTP status is 200 even when the run fails partway through the stream.
4. **Not waiting for `done`.** If the stream closes before `done`, it was cut off. Make the socket or idle read timeout (OkHttp, Apache, WebClient) longer than the longest gap between events. Here the longest gap was about 4 s, and the agent's orchestration budget is 120 s.
5. **Parsing SSE line by line.** Buffer each event until the blank line. `data:` can span several lines.
6. **Breaking the multi-turn chain.** Set `parent_message_id` to the previous **assistant** `message_id`, taken from the `metadata` event or `response.metadata`. Use 0 on the first turn.
7. **Budget exhaustion.** `status: timed_out` or `cancelled` in the final response means the agent hit `orchestration.budget`.
8. **Empty search.** `tool_results=[...results=0]` in the summary means retrieval found nothing. That is a data or filter problem, not a client problem.
9. **No diagnostics.** Log the `request_id`, HTTP status, `done`, `error`, and final `response.content` for every call. Give the request_id to Snowflake Support.
