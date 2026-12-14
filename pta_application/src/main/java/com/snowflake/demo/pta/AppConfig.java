package com.snowflake.demo.pta;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Configuration from environment variables (never hard-code tokens). */
public record AppConfig(
        String accountUrl,
        String pat,
        String database,
        String schema,
        String agent,
        boolean stream,
        int timeoutSeconds,
        int streamReadTimeoutSeconds,
        int maxRetries,
        boolean retryEmpty,
        String clientId,
        String logLevel,
        boolean traceDeltas,
        Path groundTruth,
        Path resultsDir) {

    public static AppConfig fromEnv() throws IOException {
        String url = required("SNOWFLAKE_ACCOUNT_URL").replace("_", "-"); // TLS certs use hyphens
        String pat = System.getenv("SNOWFLAKE_PAT");
        if (pat == null || pat.isBlank()) {
            String patFile = env("SNOWFLAKE_PAT_FILE", System.getProperty("user.home") + "/.snowflake/pta_pat.txt");
            pat = Files.readString(Path.of(patFile)).trim();
        }
        return new AppConfig(
                url.endsWith("/") ? url.substring(0, url.length() - 1) : url,
                pat,
                env("PTA_DATABASE", "PTA"),
                env("PTA_SCHEMA", "DOCS"),
                env("PTA_AGENT", "COLLATERAL_AGREEMENT_AGENT"),
                Boolean.parseBoolean(env("PTA_STREAM", "true")),
                Integer.parseInt(env("PTA_TIMEOUT_SECONDS", "900")),          // REST requests time out at 15 min
                Integer.parseInt(env("PTA_STREAM_READ_TIMEOUT_SECONDS", "600")), // max gap between chunks (SDK default)
                Integer.parseInt(env("PTA_MAX_RETRIES", "2")),
                Boolean.parseBoolean(env("PTA_RETRY_EMPTY", "true")),
                env("PTA_CLIENT_ID", "pta-java-demo"),
                env("PTA_LOG_LEVEL", "FINE"),
                Boolean.parseBoolean(env("PTA_TRACE_DELTAS", "false")),
                Path.of(env("PTA_GROUND_TRUTH", "../setup/ground_truth/ground_truth.json")),
                Path.of(env("PTA_RESULTS_DIR", "results")));
    }

    private static String env(String k, String def) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? def : v;
    }

    private static String required(String k) {
        String v = System.getenv(k);
        if (v == null || v.isBlank()) throw new IllegalStateException("Missing env var " + k);
        return v;
    }
}
