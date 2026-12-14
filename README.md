# PTA Collateral Agreement Search – Cortex Agent REST demo (Java)

Reference implementation of a Java client for the Snowflake Cortex Agents REST API. The client uses a
Cortex Search-backed agent over collateral agreements, checks its answers against a ground-truth set, and
logs enough detail to diagnose empty responses.

> **All documents, parties, figures, portfolio codes and contacts in this package are synthetic.**
> "Northwind Asset Management" is a fictitious firm; bank counterparty names are used illustratively and the
> agreements do not reflect any real contract. The package contains no real agreements or customer data.

| Folder | Contents |
| --- | --- |
| `setup/` | SQL and Python to build the demo: database/warehouse, sample PDFs, AI_PARSE_DOCUMENT + chunking pipeline, Cortex Search service, Cortex Agent, ground truth, app role/PAT. See `setup/README.md`. |
| `pta_application/` | Java 17 / Maven client: streaming and non-streaming `agent:run`, threads for multi-turn, retries, detailed logging. See `pta_application/README.md`. |

Quick start: run the steps in `setup/README.md`, then
```bash
cd pta_application && mvn -q package
export SNOWFLAKE_ACCOUNT_URL=https://<account_identifier>.snowflakecomputing.com
export SNOWFLAKE_PAT=<programmatic access token>
java -jar target/pta-agent-client.jar all
```
Never commit tokens. Run logs in `pta_application/results/` contain request IDs and the account URL; review them before sharing.
