"""
PTA Demo - applies 06_app_access.sql and creates a role-restricted PAT for the Java app.
The token secret is written to ~/.snowflake/pta_pat.txt (chmod 600) and never printed.

Usage: python3 06_create_pat.py --connection <connection_name> --user <USER_NAME>
"""
import argparse
import os

import snowflake.connector

HERE = os.path.dirname(os.path.abspath(__file__))

ap = argparse.ArgumentParser()
ap.add_argument("--connection", required=True, help="connection name in ~/.snowflake/connections.toml")
ap.add_argument("--user", required=True, help="Snowflake user that owns the PAT")
args = ap.parse_args()

conn = snowflake.connector.connect(connection_name=args.connection)
sql = open(os.path.join(HERE, "06_app_access.sql")).read().replace("<USER_NAME>", args.user)
for _ in conn.execute_string(sql, remove_comments=True):
    pass
print("grants applied")

cur = conn.cursor()
row = cur.execute(
    f"ALTER USER {args.user} ADD PROGRAMMATIC ACCESS TOKEN PTA_JAVA_APP "
    "ROLE_RESTRICTION = 'PTA_AGENT_USER' DAYS_TO_EXPIRY = 30 "
    "COMMENT = 'PTA Java agent REST client demo'").fetchone()
cols = [d[0].lower() for d in cur.description]
secret = row[cols.index("token_secret")]

path = os.path.expanduser("~/.snowflake/pta_pat.txt")
with open(path, "w") as f:
    f.write(secret)
os.chmod(path, 0o600)
print(f"PAT stored at {path}; account URL: https://{conn.host.replace('_', '-')}")
