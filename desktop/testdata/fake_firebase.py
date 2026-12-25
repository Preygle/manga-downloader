"""A stand-in for the parts of Firebase that MangaBinder uses, for trying accounts and sync locally.

    python desktop/testdata/fake_firebase.py [port]

Point the apps at it with MANGABINDER_FIREBASE_TEST_HOST: http://127.0.0.1:9099 when starting the
Windows app, http://10.0.2.2:9099 when building the Android app for the emulator. Any API key and
project id will do. Everything is kept in memory; GET /dump shows it.
"""
import json
import re
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

accounts = {}   # email -> {"uid", "password"}
documents = {}  # uid -> fields
requests = []
lock = threading.Lock()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        for name, value in (("Content-Type", "application/json"), ("Content-Length", str(len(data))), ("Access-Control-Allow-Origin", "*"),
                            ("Access-Control-Allow-Headers", "*, Authorization"), ("Access-Control-Allow-Methods", "GET, POST, PATCH")):
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(data)

    def error(self, code, message):
        self.reply(code, {"error": {"code": code, "message": message}})

    def do_OPTIONS(self):
        self.reply(200, {})

    def handle_request(self):
        url = urlparse(self.path)
        raw = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        with lock:
            requests.append(f"{self.command} {url.path}")
            if url.path == "/dump":
                return self.reply(200, {"accounts": sorted(accounts), "documents": documents, "requests": requests})
            if "accounts:" in url.path:
                return self.auth(url.path.rsplit(":", 1)[1], json.loads(raw))
            if url.path.endswith("/v1/token"):
                token = parse_qs(raw).get("refresh_token", [""])[0]
                uid = token.removeprefix("refresh-")
                if not any(a["uid"] == uid for a in accounts.values()):
                    return self.error(400, "INVALID_REFRESH_TOKEN")
                return self.reply(200, {"id_token": f"id-{uid}", "refresh_token": token, "expires_in": "3600"})
            match = re.search(r"/documents/users/([^/]+)$", url.path)
            if match:
                return self.document(match.group(1), parse_qs(url.query), raw)
        self.error(404, "NOT_FOUND")

    do_GET = do_POST = do_PATCH = handle_request

    def auth(self, action, body):
        email = body.get("email", "")
        account = accounts.get(email)
        if action == "signUp":
            if account:
                return self.error(400, "EMAIL_EXISTS")
            if len(body["password"]) < 6:
                return self.error(400, "WEAK_PASSWORD : Password should be at least 6 characters")
            account = accounts[email] = {"uid": f"u{len(accounts) + 1}", "password": body["password"]}
        elif action == "signInWithPassword":
            if not account or account["password"] != body["password"]:
                return self.error(400, "INVALID_LOGIN_CREDENTIALS")
        else:
            return self.reply(200, {"email": email})
        uid = account["uid"]
        self.reply(200, {"localId": uid, "idToken": f"id-{uid}", "refreshToken": f"refresh-{uid}", "expiresIn": "3600"})

    def document(self, uid, query, raw):
        if self.headers.get("Authorization") != f"Bearer id-{uid}":  # the security rules
            return self.error(403, "PERMISSION_DENIED")
        if self.command == "PATCH":
            fields = json.loads(raw)["fields"]
            stored = documents.setdefault(uid, {})
            for name in query.get("updateMask.fieldPaths", list(fields)):
                stored[name] = fields[name]
        if uid not in documents:
            return self.error(404, "NOT_FOUND")
        self.reply(200, {"fields": documents[uid]})


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 9099
    print(f"Fake Firebase on http://127.0.0.1:{port}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
