#!/bin/zsh
# Builds the client, runs an error-path check (unknown agent -> HTTP 404) and the full ground truth.
# Usage: ./run_validation.sh   (needs SNOWFLAKE_ACCOUNT_URL; PAT from SNOWFLAKE_PAT or ~/.snowflake/pta_pat.txt)
set -e
cd "$(dirname "$0")"
: "${SNOWFLAKE_ACCOUNT_URL:?Set SNOWFLAKE_ACCOUNT_URL, e.g. https://<account_identifier>.snowflakecomputing.com}"
export SNOWFLAKE_ACCOUNT_URL

mvn -q -DskipTests package

echo "== Error path: unknown agent (expect HTTP 401/404 code 399513, no retry) =="
PTA_AGENT=DOES_NOT_EXIST java -jar target/pta-agent-client.jar ask "test" || true
latest=$(ls -td results/run_* | head -1)
grep -E "HTTP_ERROR|SUMMARY|RETRY" "$latest/agent.log" | cut -c1-400 || true

echo "== Ground truth (single + multi-turn) =="
java -jar target/pta-agent-client.jar all | grep -E "PASS|FAIL|Passed|corr=|thread_id|no assistant"
