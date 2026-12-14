-- =====================================================================
-- PTA Demo - 06 Least-privilege role + Programmatic Access Token for the Java app
-- =====================================================================
USE ROLE ACCOUNTADMIN;

CREATE ROLE IF NOT EXISTS PTA_AGENT_USER;
GRANT DATABASE ROLE SNOWFLAKE.CORTEX_USER          TO ROLE PTA_AGENT_USER;
GRANT USAGE ON WAREHOUSE PTA                        TO ROLE PTA_AGENT_USER;
GRANT USAGE ON DATABASE PTA                         TO ROLE PTA_AGENT_USER;
GRANT USAGE ON SCHEMA PTA.DOCS                      TO ROLE PTA_AGENT_USER;
GRANT USAGE ON CORTEX SEARCH SERVICE PTA.DOCS.AGREEMENT_SEARCH TO ROLE PTA_AGENT_USER;
GRANT USAGE ON AGENT PTA.DOCS.COLLATERAL_AGREEMENT_AGENT       TO ROLE PTA_AGENT_USER;
GRANT ROLE PTA_AGENT_USER TO USER <USER_NAME>;

-- PAT restricted to the role above. The token secret is returned ONCE - store it in the local
-- secret store / env var SNOWFLAKE_PAT; never commit it.
-- ALTER USER <USER_NAME> ADD PROGRAMMATIC ACCESS TOKEN PTA_JAVA_APP
--   ROLE_RESTRICTION = 'PTA_AGENT_USER' DAYS_TO_EXPIRY = 30
--   COMMENT = 'PTA Java agent REST client demo';
