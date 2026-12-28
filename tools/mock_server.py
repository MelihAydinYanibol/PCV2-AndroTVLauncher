"""Tiny stand-in for PCV2's TV endpoints (docs/TV_API.md), for trying the launcher.

    python tools/mock_server.py --token test-token --limit 600

Change the rules while it runs:
    curl -X POST http://localhost:5035/mock -d '{"limit": 60}'
    curl -X POST http://localhost:5035/mock -d '{"lockdown": true}'
    curl -X POST http://localhost:5035/mock -d '{"apps": {"com.google.android.youtube.tv": 30}}'
"""
import argparse
import json
import time
from datetime import date
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

rules = {"limit": 600, "lockdown": False, "apps": {}}
usage = {}  # user -> date -> device -> {app: seconds}


class Handler(BaseHTTPRequestHandler):
    def send(self, code, body):
        raw = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def ok_token(self):
        if self.headers.get("Authorization") == f"Bearer {args.token}":
            return True
        self.send(401, {"status": "error", "message": "Unauthorized"})
        return False

    def do_GET(self):
        if not self.ok_token():
            return
        if self.path == "/api/tv/status":
            return self.send(200, {"status": "success", "data": {"api": 1}})
        self.send(404, {"status": "error", "message": "Not found"})

    def do_POST(self):
        raw = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        body = json.loads(raw or b"{}")
        if self.path == "/mock":
            rules.update(body)
            return self.send(200, {"rules": rules, "usage": usage})
        if not self.ok_token():
            return
        if self.path == "/api/tv/presence":
            return self.send(200, {"status": "success", "data": {}})
        if self.path != "/api/tv/sync":
            return self.send(404, {"status": "error", "message": "Not found"})
        days = usage.setdefault(body["user"], {})
        for day, apps in body["usage"].items():
            days.setdefault(day, {})[body["device"]] = apps  # totals: replace, don't add
        today = days.get(body["date"], {}).values()
        used = lambda app: sum(d.get(app, 0) for d in today)
        left = None if rules["limit"] is None else max(0, rules["limit"] - used("OVERALL"))
        locked = rules["lockdown"]
        self.send(200, {"status": "success", "data": {
            "server_date": date.today().isoformat(),
            "allowed": not locked and left != 0,
            "remaining_seconds": 0 if locked else left,
            "reason": "lockdown" if locked else "limit" if left == 0 else None,
            "message": None,
            "blocked_until": int(time.time()) + 3600 if locked else None,
            "apps": {a: {"remaining_seconds": max(0, s - used(a))} for a, s in rules["apps"].items()},
        }})


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--port", type=int, default=5035)
    p.add_argument("--host", default="127.0.0.1", help="use 0.0.0.0 to reach it from a real TV")
    p.add_argument("--token", default="test-token")
    p.add_argument("--limit", type=int, default=600)
    args = p.parse_args()
    rules["limit"] = args.limit
    ThreadingHTTPServer((args.host, args.port), Handler).serve_forever()
