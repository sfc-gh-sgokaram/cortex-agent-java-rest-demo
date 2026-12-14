-- =====================================================================
-- PTA Demo - 02 Ingestion pipeline
-- Stage PDFs -> AI_PARSE_DOCUMENT (LAYOUT, per page) -> SPLIT_TEXT_RECURSIVE_CHARACTER
--            -> PTA.DOCS.DOCUMENT_CHUNKS (main source table for Cortex Search)
-- =====================================================================
USE ROLE ACCOUNTADMIN;
USE WAREHOUSE PTA;
USE SCHEMA PTA.DOCS;

-- Document-level agreement metadata (in production this comes from the collateral system of record)
CREATE OR REPLACE TABLE AGREEMENT_METADATA (
    DOCUMENT_NAME     STRING,
    AGREEMENT_ID      STRING,
    AGREEMENT_TYPE    STRING,
    AGREEMENT_STATUS  STRING,
    PORTFOLIOS        STRING,
    BROKER_TICKER     STRING,
    BROKER_CODE       STRING,
    AGREEMENT_NAME    STRING
);

INSERT INTO AGREEMENT_METADATA VALUES
 ('DB_ISDA2002_CSA_AGR-DB-2019-0412.pdf','AGR-DB-2019-0412','ISDA_CSA','ACTIVE','NAM-GA-001,NAM-GA-002','DB','DBAG-NY','Deutsche Bank ISDA 2002 / NY CSA - Global Allocation'),
 ('BARC_2016_VM_CSA_EnglishLaw_AGR-BARC-2021-0087.pdf','AGR-BARC-2021-0087','VM_CSA','ACTIVE','NAM-SIO-100,NAM-SIO-200','BCS','BARC-LDN','Barclays 2016 VM CSA (English Law) - Strategic Income'),
 ('GS_2018_IM_CSA_AGR-GS-2022-0233.pdf','AGR-GS-2022-0233','IM_CSA','ACTIVE','NAM-TRF-010','GS','GSI-LDN','Goldman Sachs 2018 IM CSA - Total Return Fund'),
 ('JPM_GMRA2011_AGR-JPM-2017-0158.pdf','AGR-JPM-2017-0158','GMRA','TERMINATED','NAM-LIQ-TF1','JPM','JPMS-PLC','J.P. Morgan GMRA 2011 - Liquidity Funds TempFund');

-- Raw parse output, one row per document page
CREATE TABLE IF NOT EXISTS PARSED_PAGES (
    DOCUMENT_ID    STRING,
    DOCUMENT_NAME  STRING,
    PAGE_NUMBER    INT,
    PAGE_CONTENT   STRING,
    INGESTION_ID   STRING,
    PARSED_TIME    TIMESTAMP_NTZ
);

-- Main source table
CREATE TABLE IF NOT EXISTS DOCUMENT_CHUNKS (
    CHUNK_TEXT        STRING,
    DOCUMENT_ID       STRING,
    CHUNK_ID          STRING,
    CREATED_TIME      TIMESTAMP_NTZ,
    INGESTION_ID      STRING,
    CHUNK_ORDER       INT,
    USERID            STRING,
    AGREEMENT_ID      STRING,
    AGREEMENT_TYPE    STRING,
    AGREEMENT_STATUS  STRING,
    PORTFOLIOS        STRING,
    BROKER_TICKER     STRING,
    BROKER_CODE       STRING,
    AGREEMENT_NAME    STRING,
    PAGE_NUMBER       INT,
    DOCUMENT_NAME     STRING
);

-- Idempotent ingestion: parses only documents not yet in PARSED_PAGES (pass TRUE to rebuild everything)
CREATE OR REPLACE PROCEDURE INGEST_AGREEMENTS(FULL_REFRESH BOOLEAN)
RETURNS STRING
LANGUAGE SQL
AS
$$
DECLARE
    ingestion_id STRING DEFAULT UUID_STRING();
    n_pages INT;
    n_chunks INT;
BEGIN
    ALTER STAGE PTA.DOCS.AGREEMENTS_STAGE REFRESH;

    IF (:FULL_REFRESH) THEN
        TRUNCATE TABLE PTA.DOCS.PARSED_PAGES;
        TRUNCATE TABLE PTA.DOCS.DOCUMENT_CHUNKS;
    END IF;

    INSERT INTO PTA.DOCS.PARSED_PAGES
    WITH new_docs AS (
        SELECT d.relative_path
        FROM DIRECTORY(@PTA.DOCS.AGREEMENTS_STAGE) d
        WHERE d.relative_path ILIKE '%.pdf'
          AND d.relative_path NOT IN (SELECT DISTINCT DOCUMENT_NAME FROM PTA.DOCS.PARSED_PAGES)
    ),
    parsed AS (
        SELECT relative_path,
               AI_PARSE_DOCUMENT(TO_FILE('@PTA.DOCS.AGREEMENTS_STAGE', relative_path),
                                 {'mode': 'LAYOUT', 'page_split': TRUE}) AS doc
        FROM new_docs
    )
    SELECT 'DOC-' || UPPER(LEFT(MD5(relative_path), 12)),
           relative_path,
           p.index + 1,
           p.value:content::STRING,
           :ingestion_id,
           CURRENT_TIMESTAMP()::TIMESTAMP_NTZ
    FROM parsed, LATERAL FLATTEN(input => doc:pages) p;

    n_pages := SQLROWCOUNT;

    INSERT INTO PTA.DOCS.DOCUMENT_CHUNKS
    WITH chunks AS (
        SELECT pp.DOCUMENT_ID, pp.DOCUMENT_NAME, pp.PAGE_NUMBER, pp.INGESTION_ID,
               c.index AS page_chunk_idx, c.value::STRING AS chunk_text
        FROM PTA.DOCS.PARSED_PAGES pp,
             LATERAL FLATTEN(input => SNOWFLAKE.CORTEX.SPLIT_TEXT_RECURSIVE_CHARACTER(
                 pp.PAGE_CONTENT, 'markdown', 1500, 200)) c
        WHERE pp.INGESTION_ID = :ingestion_id
    )
    SELECT c.chunk_text,
           c.DOCUMENT_ID,
           c.DOCUMENT_ID || '-P' || LPAD(c.PAGE_NUMBER, 3, '0') || '-C' || LPAD(c.page_chunk_idx, 3, '0'),
           CURRENT_TIMESTAMP()::TIMESTAMP_NTZ,
           c.INGESTION_ID,
           ROW_NUMBER() OVER (PARTITION BY c.DOCUMENT_ID ORDER BY c.PAGE_NUMBER, c.page_chunk_idx),
           CURRENT_USER(),
           m.AGREEMENT_ID, m.AGREEMENT_TYPE, m.AGREEMENT_STATUS, m.PORTFOLIOS,
           m.BROKER_TICKER, m.BROKER_CODE, m.AGREEMENT_NAME,
           c.PAGE_NUMBER,
           c.DOCUMENT_NAME
    FROM chunks c
    LEFT JOIN PTA.DOCS.AGREEMENT_METADATA m ON m.DOCUMENT_NAME = c.DOCUMENT_NAME;

    n_chunks := SQLROWCOUNT;
    RETURN 'ingestion_id=' || :ingestion_id || ' pages=' || :n_pages || ' chunks=' || :n_chunks;
END;
$$;

CALL INGEST_AGREEMENTS(TRUE);

-- Optional automation: pick up newly uploaded PDFs every hour (incremental; created suspended)
CREATE OR REPLACE TASK INGEST_AGREEMENTS_TASK
  WAREHOUSE = PTA
  SCHEDULE = '60 MINUTE'
AS
  CALL PTA.DOCS.INGEST_AGREEMENTS(FALSE);
-- ALTER TASK INGEST_AGREEMENTS_TASK RESUME;

SELECT DOCUMENT_NAME, COUNT(*) chunks, MAX(PAGE_NUMBER) pages FROM DOCUMENT_CHUNKS GROUP BY 1;
