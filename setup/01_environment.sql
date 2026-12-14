-- =====================================================================
-- PTA (Post Trade Accounting) Demo - 01 Environment
-- Database, warehouse, schema, stage for collateral agreement documents
-- =====================================================================
USE ROLE ACCOUNTADMIN;

CREATE DATABASE IF NOT EXISTS PTA;
CREATE SCHEMA IF NOT EXISTS PTA.DOCS;

CREATE WAREHOUSE IF NOT EXISTS PTA
  WAREHOUSE_SIZE = 'XSMALL'
  AUTO_SUSPEND = 60
  AUTO_RESUME = TRUE
  INITIALLY_SUSPENDED = TRUE;

USE WAREHOUSE PTA;
USE SCHEMA PTA.DOCS;

-- Internal stage with server-side encryption (required by AI_PARSE_DOCUMENT) + directory table
CREATE STAGE IF NOT EXISTS PTA.DOCS.AGREEMENTS_STAGE
  DIRECTORY = (ENABLE = TRUE)
  ENCRYPTION = (TYPE = 'SNOWFLAKE_SSE');

-- Upload PDFs (run from SnowSQL / snow CLI in the setup directory):
--   PUT file://documents/*.pdf @PTA.DOCS.AGREEMENTS_STAGE AUTO_COMPRESS=FALSE OVERWRITE=TRUE;
--   ALTER STAGE PTA.DOCS.AGREEMENTS_STAGE REFRESH;
