# PTA Demo – Setup

Scripts use `ACCOUNTADMIN` for convenience in a demo account. In a shared environment, substitute a role with CREATE DATABASE, CREATE WAREHOUSE, the SNOWFLAKE.CORTEX_USER database role and privileges to create roles and programmatic access tokens.

Run in order:
| Step | File | Creates |
| --- | --- | --- |
| 1 | `01_environment.sql` | Database `PTA`, warehouse `PTA` (XS), schema `PTA.DOCS`, stage `AGREEMENTS_STAGE` (SSE, directory) |
| 2 | `generate_documents.py` | 4 synthetic PDFs in `documents/`: DB ISDA/NY CSA, Barclays 2016 VM CSA, GS 2018 IM CSA, JPM GMRA (terminated). After generating, PUT them to the stage. |
| 3 | `02_pipeline.sql` | `AGREEMENT_METADATA`, `PARSED_PAGES`, `DOCUMENT_CHUNKS` (main table), proc `INGEST_AGREEMENTS(full_refresh)`, task `INGEST_AGREEMENTS_TASK` (suspended). The pipeline runs AI_PARSE_DOCUMENT (LAYOUT, page_split) and then SPLIT_TEXT_RECURSIVE_CHARACTER (1500/200). |
| 4 | `03_search_service.sql` | `PTA.DOCS.AGREEMENT_SEARCH`, built on `CHUNK_TEXT`, with filterable attributes (agreement id/type/status, broker, portfolios) |
| 5 | `04_agent.sql` | `PTA.DOCS.COLLATERAL_AGREEMENT_AGENT`, which uses the AgreementSearch tool |
| 6 | `05_validate_setup.py` | Retrieval recall@5 and agent accuracy against `ground_truth/ground_truth.json` |
| 7 | `06_app_access.sql`, `06_create_pat.py` | Role `PTA_AGENT_USER`, plus a PAT `PTA_JAVA_APP` restricted to that role. The PAT is valid for 30 days and stored at `~/.snowflake/pta_pat.txt`. |

`05_validate_setup.py` prints retrieval recall@5 and agent accuracy.
All documents and terms are fictitious.
