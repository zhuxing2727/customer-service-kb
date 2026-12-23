"""Local append-only deletion receipts. SQLite persistence; not a production WORM store."""
from datetime import datetime, timezone
import hashlib
import json
import os
import sqlite3
from fastapi import FastAPI, Header, HTTPException, Request
from fastapi.responses import Response

app = FastAPI(docs_url=None, redoc_url=None)
DB = "/ledger/receipts.sqlite3"


def connection():
    db = sqlite3.connect(DB, timeout=30)
    db.execute("PRAGMA journal_mode=WAL")
    db.execute("PRAGMA synchronous=FULL")
    db.execute("CREATE TABLE IF NOT EXISTS receipts (seq INTEGER PRIMARY KEY AUTOINCREMENT, tenant TEXT NOT NULL, request TEXT NOT NULL, body TEXT NOT NULL, sha TEXT NOT NULL, time TEXT NOT NULL, UNIQUE(tenant, request))")
    db.execute("CREATE TRIGGER IF NOT EXISTS no_update BEFORE UPDATE ON receipts BEGIN SELECT RAISE(ABORT, 'append only'); END")
    db.execute("CREATE TRIGGER IF NOT EXISTS no_delete BEFORE DELETE ON receipts BEGIN SELECT RAISE(ABORT, 'append only'); END")
    db.commit()
    return db


def authorize(authorization):
    import hmac
    expected = "Bearer " + os.environ["DELETION_LEDGER_TOKEN"]
    if not hmac.compare_digest(authorization or "", expected):
        raise HTTPException(401)


def proof(row):
    seq, tenant, request, body, sha, time = row
    return {"immutable": True, "committed": True, "tenantId": tenant, "requestId": request,
            "snapshotJson": body, "sha256": sha, "confirmedAt": time,
            "ledgerKey": f"local/{tenant}/{request}", "highWatermark": seq}


@app.get("/health")
def health():
    with connection() as db:
        db.execute("SELECT 1").fetchone()
    return {"status": "ok", "storage": "local-sqlite"}


@app.put("/v1/tenants/{tenant}/intents/{request_id}")
async def append(tenant: str, request_id: str, request: Request, authorization: str = Header(default=""), x_content_sha256: str = Header(default=""), if_none_match: str = Header(default="")):
    authorize(authorization)
    if not tenant.isdecimal() or not request_id.isdecimal() or if_none_match != "*":
        raise HTTPException(400)
    body = bytearray()
    async for part in request.stream():
        body.extend(part)
        if len(body) > 262144:
            raise HTTPException(413)
    digest = hashlib.sha256(body).hexdigest()
    if digest != x_content_sha256:
        raise HTTPException(400)
    text = body.decode("utf-8")
    json.loads(text)
    now = datetime.now(timezone.utc).isoformat()
    with connection() as db:
        try:
            db.execute("INSERT INTO receipts(tenant,request,body,sha,time) VALUES(?,?,?,?,?)", (tenant, request_id, text, digest, now))
            db.commit()
        except sqlite3.IntegrityError:
            return Response(status_code=412)
    return Response(status_code=201)


@app.get("/v1/tenants/{tenant}/intents/{request_id}")
def read(tenant: str, request_id: str, authorization: str = Header(default="")):
    authorize(authorization)
    with connection() as db:
        row = db.execute("SELECT * FROM receipts WHERE tenant=? AND request=?", (tenant, request_id)).fetchone()
    if not row:
        raise HTTPException(404)
    return proof(row)


@app.get("/v1/tenants/{tenant}/recovery")
def recovery(tenant: str, cutoff: str, authorization: str = Header(default="")):
    authorize(authorization)
    until = datetime.fromisoformat(cutoff.replace("Z", "+00:00"))
    now = datetime.now(timezone.utc)
    if until.tzinfo is None or until > now:
        raise HTTPException(400)
    with connection() as db:
        rows = db.execute("SELECT * FROM receipts WHERE tenant=? ORDER BY seq", (tenant,)).fetchall()
    return {"immutable": True, "committed": True, "tenantId": tenant, "pendingIntentsIncluded": True,
            "highWatermark": rows[-1][0] if rows else 0, "coveredThrough": now.isoformat(),
            "intents": [{"requestId": r[2], "sha256": r[4]} for r in rows]}
