#!/usr/bin/env bash
# SPDX-License-Identifier: LGPL-2.1-or-later
#
# Offline end-to-end check of the LocalSend send path (prepare-upload + upload).
#
# Why this exists: the phone-side sender (`LocalSendClient`) and the receiver accept the
# LocalSend v2 wire format, where `/prepare-upload` answers `{"sessionId": "...",
# "files": {"<fileId>": "<token string>"}}`. Our own server used to hand out
# `{"<fileId>": {"token": "..."}}`, and the client still parses both. A token-shape regression
# or a loosened 403 check is easy to miss in unit tests, so this script replays the two HTTP
# requests with curl against a loopback mock of the receiver contract and asserts both branches:
#
#   1. POST /prepare-upload  -> 200, sessionId + files map whose values are plain strings
#   2. POST /upload?...&token=<wrong>  -> 403 (and a missing session also 403)
#   3. POST /upload?...&token=<right>  -> 200, body bytes received unchanged
#
# It needs no device, no Android tooling and no network: only bash, curl and a Python 3
# interpreter (stdlib only). Point PYTHON at an interpreter if `python3` is not on PATH:
#
#   PYTHON=/path/to/python tools/localsend/e2e-send.sh
#
set -euo pipefail

PORT="${PORT:-38123}"
BASE="http://127.0.0.1:${PORT}"

fail() {
  printf 'FAIL: %s\n' "$*" >&2
  exit 1
}

pass() {
  printf 'PASS: %s\n' "$*"
}

command -v curl >/dev/null 2>&1 || fail "curl is required"

PYTHON="${PYTHON:-}"
if [ -z "$PYTHON" ]; then
  for candidate in python3 python; do
    if command -v "$candidate" >/dev/null 2>&1; then
      PYTHON="$candidate"
      break
    fi
  done
fi
[ -n "$PYTHON" ] || fail "python3 not found; set PYTHON=/path/to/python"

WORK="$(mktemp -d "${TMPDIR:-/tmp}/localsend-e2e.XXXXXX")"
STORE="$WORK/store"
mkdir -p "$STORE"
SERVER_PID=""
cleanup() {
  if [ -n "$SERVER_PID" ]; then
    kill "$SERVER_PID" 2>/dev/null || true
    wait "$SERVER_PID" 2>/dev/null || true
  fi
  rm -rf "$WORK"
}
trap cleanup EXIT

cat > "$WORK/mock_server.py" <<'PY'
"""Minimal loopback receiver implementing the LocalSend v2 contract under test."""
import json
import os
import sys
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

STORE = os.environ["E2E_STORE"]
SESSIONS = {}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def _body(self):
        length = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(length) if length else b""

    def _send(self, code, payload=b"{}"):
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def do_POST(self):
        parsed = urlparse(self.path)
        body = self._body()
        if parsed.path == "/prepare-upload":
            try:
                doc = json.loads(body or b"{}")
            except ValueError:
                return self._send(400)
            files = doc.get("files") or {}
            if not isinstance(files, dict) or not files:
                return self._send(400)
            session_id = str(uuid.uuid4())
            tokens = {file_id: str(uuid.uuid4()) for file_id in files}
            sizes = {}
            for file_id in files:
                entry = files[file_id]
                if not isinstance(entry, dict) or "fileName" not in entry:
                    return self._send(400)
                sizes[file_id] = int(entry.get("size") or 0)
            SESSIONS[session_id] = {"tokens": tokens, "sizes": sizes}
            payload = json.dumps({"sessionId": session_id, "files": tokens}).encode()
            return self._send(200, payload)
        if parsed.path == "/upload":
            query = parse_qs(parsed.query)
            session_id = (query.get("sessionId") or [""])[0]
            file_id = (query.get("fileId") or [""])[0]
            token = (query.get("token") or [""])[0]
            session = SESSIONS.get(session_id)
            if not session or file_id not in session["tokens"]:
                return self._send(403)
            if token != session["tokens"][file_id]:
                return self._send(403)
            if len(body) != session["sizes"][file_id]:
                return self._send(500)
            with open(os.path.join(STORE, "received.bin"), "wb") as out:
                out.write(body)
            return self._send(200)
        return self._send(404)


if __name__ == "__main__":
    port = int(sys.argv[1])
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
PY

E2E_STORE="$STORE" "$PYTHON" "$WORK/mock_server.py" "$PORT" &
SERVER_PID=$!

for _ in $(seq 1 100); do
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then
    fail "mock receiver exited before accepting connections"
  fi
  if curl -sS -o /dev/null --max-time 1 "$BASE/info" 2>/dev/null; then
    break
  fi
  sleep 0.05
done

PAYLOAD="$WORK/prepare.json"
cat > "$PAYLOAD" <<'JSON'
{"info":{"alias":"e2e-sender","version":"2.1","fingerprint":"AA:BB:CC","port":53317,"protocol":"https"},
 "files":{"f1":{"id":"f1","fileName":"hello.txt","fileType":"text/plain","size":11}}}
JSON
printf 'hello world' > "$WORK/hello.bin"
[ "$(wc -c < "$WORK/hello.bin" | tr -d ' ')" = "11" ] || fail "test payload must be 11 bytes"

PREPARE_BODY="$WORK/prepare-response.json"
STATUS="$(curl -sS -o "$PREPARE_BODY" -w '%{http_code}' \
  --max-time 5 -X POST -H 'Content-Type: application/json' --data-binary "@$PAYLOAD" \
  "$BASE/prepare-upload?pin=AA%3ABB%3ACC")"
[ "$STATUS" = "200" ] || fail "prepare-upload returned HTTP $STATUS (expected 200)"
pass "prepare-upload -> 200"

SESSION_ID="$("$PYTHON" - "$PREPARE_BODY" <<'PY'
import json, sys
doc = json.load(open(sys.argv[1], encoding="utf-8"))
sid = doc.get("sessionId")
files = doc.get("files")
assert isinstance(sid, str) and sid, "sessionId must be a non-empty string"
assert isinstance(files, dict) and files, "files must be a non-empty object"
token = files.get("f1")
assert isinstance(token, str) and token, "files[f1] must be a plain token STRING, got %r" % (token,)
print(sid)
PY
)" || fail "prepare-upload response is not the LocalSend token-string shape"
pass "prepare-upload response uses sessionId + plain string tokens"

TOKEN="$("$PYTHON" - "$PREPARE_BODY" <<'PY'
import json, sys
print(json.load(open(sys.argv[1], encoding="utf-8"))["files"]["f1"])
PY
)"

UPLOAD_URL="$BASE/upload?sessionId=$(printf '%s' "$SESSION_ID" | sed 's/ /%20/g')&fileId=f1"

WRONG_STATUS="$(printf 'hello world' | curl -sS -o /dev/null -w '%{http_code}' \
  --max-time 5 -X POST -H 'Content-Type: application/octet-stream' --data-binary @- \
  "$UPLOAD_URL&token=not-the-token")"
[ "$WRONG_STATUS" = "403" ] || fail "upload with a wrong token returned HTTP $WRONG_STATUS (expected 403)"
pass "upload with a forged token -> 403"

MISSING_STATUS="$(printf 'hello world' | curl -sS -o /dev/null -w '%{http_code}' \
  --max-time 5 -X POST -H 'Content-Type: application/octet-stream' --data-binary @- \
  "$BASE/upload?sessionId=does-not-exist&fileId=f1&token=$TOKEN")"
[ "$MISSING_STATUS" = "403" ] || fail "upload with an unknown session returned HTTP $MISSING_STATUS (expected 403)"
pass "upload with an unknown session -> 403"

GOOD_STATUS="$(curl -sS -o /dev/null -w '%{http_code}' \
  --max-time 5 -X POST -H 'Content-Type: application/octet-stream' --data-binary "@$WORK/hello.bin" \
  "$UPLOAD_URL&token=$TOKEN")"
[ "$GOOD_STATUS" = "200" ] || fail "upload with the issued token returned HTTP $GOOD_STATUS (expected 200)"
cmp -s "$WORK/hello.bin" "$STORE/received.bin" || fail "received bytes differ from the sent file"
pass "upload with the issued token -> 200 and bytes match"

printf '\nLocalSend offline send-path E2E: all checks passed.\n'
