# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""A throwaway JSON API for the REST connector's live check (CWBA-653), on 127.0.0.1 only.

  python3 -I lc-rest-api.py <port> <bearer-token>

GET    /api/items?page=N&per_page=M   {"data": [...]} two rows per page by default, page paging
POST   /api/items                     a row or a list of rows; added
DELETE /api/items                     every row removed
PUT    /api/items/<id>                the row with that id replaced or added
GET    /api/colors                    a read-only list (no write paths)
GET    /api/_log                      what was called, without headers (for the test)
Every call needs "Authorization: Bearer <token>" (401 otherwise); /api/_log too.
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

PORT, TOKEN = int(sys.argv[1]), sys.argv[2]
ITEMS = [{"id": 1, "name": "Zoë", "price": 12.5, "ok": True, "day": "2026-12-22"},
         {"id": 2, "name": "Ann", "price": 7.25, "ok": False, "day": "2026-12-23"},
         {"id": 3, "name": "Bo", "price": 100.0, "ok": True, "day": "2026-12-24"}]
COLORS = [{"code": "r", "label": "red"}, {"code": "g", "label": "green"}]
LOG = []


class Api(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def answer(self, status, body=None):
        data = b"" if body is None else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def body(self):
        n = int(self.headers.get("Content-Length") or 0)
        return json.loads(self.rfile.read(n) or b"null")

    def route(self, method):
        url = urlparse(self.path)
        LOG.append({"method": method, "path": url.path, "query": sorted(parse_qs(url.query))})
        if self.headers.get("Authorization") != "Bearer " + TOKEN:
            return self.answer(401, {"error": "sign in"})
        q = {k: v[0] for k, v in parse_qs(url.query).items()}
        if url.path == "/api/_log" and method == "GET":
            return self.answer(200, LOG[:-1])
        if url.path == "/api/colors" and method == "GET":
            return self.answer(200, COLORS)
        if url.path == "/api/items":
            if method == "GET":
                page, size = int(q.get("page", 1)), int(q.get("per_page", 2))
                return self.answer(200, {"data": ITEMS[(page - 1) * size: page * size]})
            if method == "POST":
                got = self.body()
                ITEMS.extend(got if isinstance(got, list) else [got])
                return self.answer(201, {"added": len(got) if isinstance(got, list) else 1})
            if method == "DELETE":
                ITEMS.clear()
                return self.answer(204)
        if url.path.startswith("/api/items/") and method == "PUT":
            key = url.path.rsplit("/", 1)[1]
            row = self.body()
            ITEMS[:] = [r for r in ITEMS if str(r.get("id")) != key] + [row]
            return self.answer(200, row)
        return self.answer(404, {"error": "no such path"})

    def do_GET(self):
        self.route("GET")

    def do_POST(self):
        self.route("POST")

    def do_PUT(self):
        self.route("PUT")

    def do_DELETE(self):
        self.route("DELETE")


ThreadingHTTPServer(("127.0.0.1", PORT), Api).serve_forever()
