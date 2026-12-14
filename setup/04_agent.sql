-- =====================================================================
-- PTA Demo - 04 Cortex Agent using the AGREEMENT_SEARCH service
-- =====================================================================
USE ROLE ACCOUNTADMIN;
USE WAREHOUSE PTA;
USE SCHEMA PTA.DOCS;

CREATE OR REPLACE AGENT PTA.DOCS.COLLATERAL_AGREEMENT_AGENT
  COMMENT = 'Post Trade Accounting - collateral agreement Q&A (ISDA/CSA/GMRA)'
  PROFILE = '{"display_name": "PTA Collateral Agreement Assistant"}'
  FROM SPECIFICATION
  $$
  models:
    orchestration: auto

  orchestration:
    budget:
      seconds: 120
      tokens: 32000

  instructions:
    orchestration: >
      You answer questions from Northwind Post Trade Accounting about collateral agreements
      (ISDA Master Agreements, Credit Support Annexes for VM and IM, Credit Support Deeds, GMRAs)
      with counterparties such as Deutsche Bank, Barclays, Goldman Sachs and J.P. Morgan.
      Always use the AgreementSearch tool before answering; never answer from memory.
      When the user names a counterparty, filter or focus on that counterparty's agreement.
      For follow-up questions, resolve references (e.g. "that agreement", "the same broker")
      from the conversation history.
    response: >
      Answer concisely and precisely. Quote exact figures, currencies, times and percentages
      as written in the agreement. Always state the agreement ID (e.g. AGR-DB-2019-0412) and
      the page number you relied on. If the agreement status is TERMINATED, say so.
      If the documents do not contain the answer, say "Not found in the agreements" rather
      than guessing.
    sample_questions:
      - question: "What is the Minimum Transfer Amount under the Barclays CSA?"
      - question: "Who is the Valuation Agent in the Deutsche Bank agreement?"
      - question: "What is the IM threshold with Goldman Sachs?"

  tools:
    - tool_spec:
        type: "cortex_search"
        name: "AgreementSearch"
        description: >
          Searches the text of Northwind collateral agreements (ISDA, CSA, IM CSA, GMRA).
          Returns chunks with AGREEMENT_ID, AGREEMENT_NAME, AGREEMENT_STATUS, BROKER_TICKER
          (DB, BCS, GS, JPM), PORTFOLIOS and PAGE_NUMBER. Use for thresholds, minimum transfer
          amounts, eligible collateral, haircuts, valuation agent, notification times,
          interest rates, governing law, custodians, portfolios and agreement status.

  tool_resources:
    AgreementSearch:
      search_service: "PTA.DOCS.AGREEMENT_SEARCH"
      max_results: 5
      id_column: "CHUNK_ID"
      title_column: "AGREEMENT_NAME"
  $$;

SHOW AGENTS IN SCHEMA PTA.DOCS;
