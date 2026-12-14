"""
PTA Demo - 05 End-to-end setup validation against ground_truth/ground_truth.json
  1. Retrieval: expected agreement appears in Cortex Search top-5 for each question
  2. Agent:     agent:run (REST, non-streaming) answer contains expected facts

Usage: python3 05_validate_setup.py --connection <connection_name>
"""
import argparse
import json
import os
import re

import requests
import snowflake.connector

HERE = os.path.dirname(os.path.abspath(__file__))
SERVICE = "PTA.DOCS.AGREEMENT_SEARCH"
AGENT_URL = "/api/v2/databases/PTA/schemas/DOCS/agents/COLLATERAL_AGREEMENT_AGENT:run"


def norm(s):
    return re.sub(r"[\s,]+", "", s.lower())


def matches(answer, expected_all):
    a = norm(answer)
    return [g for g in expected_all if not any(norm(alt) in a for alt in g)]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--connection", required=True, help="connection name in ~/.snowflake/connections.toml")
    args = ap.parse_args()

    gt = json.load(open(os.path.join(HERE, "ground_truth", "ground_truth.json")))
    conn = snowflake.connector.connect(connection_name=args.connection)
    cur = conn.cursor()
    host = conn.host.replace("_", "-")  # underscores in account names are not valid in TLS hostnames

    # 1. Retrieval
    print("== Retrieval (Cortex Search top-5) ==")
    hits = 0
    for case in gt["single_turn"]:
        payload = json.dumps({"query": case["question"], "columns": ["AGREEMENT_ID", "PAGE_NUMBER"], "limit": 5})
        res = json.loads(cur.execute("SELECT SNOWFLAKE.CORTEX.SEARCH_PREVIEW(%s, %s)", (SERVICE, payload)).fetchone()[0])
        ids = [r["AGREEMENT_ID"] for r in res["results"]]
        ok = case["expected_agreement_id"] in ids
        hits += ok
        print(f"  {'PASS' if ok else 'FAIL'} {case['id']} top1={ids[0] if ids else None}")
    print(f"  recall@5 = {hits}/{len(gt['single_turn'])}")

    # 2. Agent (single-turn, non-streaming) using the connector session token
    print("== Agent answers (REST agent:run, stream=false) ==")
    headers = {"Authorization": f'Snowflake Token="{conn.rest.token}"',
               "Content-Type": "application/json", "Accept": "application/json"}
    passed = 0
    for case in gt["single_turn"]:
        body = {"messages": [{"role": "user", "content": [{"type": "text", "text": case["question"]}]}], "stream": False}
        r = requests.post(f"https://{host}{AGENT_URL}", headers=headers, json=body, timeout=180)
        r.raise_for_status()
        resp = r.json()
        text = "".join(c.get("text", "") for c in resp.get("content", []) if c.get("type") == "text")
        missing = matches(text, case["expected_all"])
        ok = bool(text.strip()) and not missing
        passed += ok
        print(f"  {'PASS' if ok else 'FAIL'} {case['id']} status={resp.get('status')} chars={len(text)}"
              + (f" missing={missing}" if missing else ""))
        if not ok:
            print("     answer:", text[:400].replace("\n", " "))
    print(f"  agent accuracy = {passed}/{len(gt['single_turn'])}")


if __name__ == "__main__":
    main()
