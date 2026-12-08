#!/usr/bin/env python3
"""Serve the API explorer on http://localhost:8088 (127.0.0.1 only).

Only /api-explorer/** and /api/openapi/*.yaml are served, never the rest of the repo (.env, terraform.tfvars ...).
  python scripts/explorer.py [--port 8088]
"""
from __future__ import annotations

import argparse
import functools
import re
import sys
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ALLOWED = re.compile(r"^/(api-explorer/[A-Za-z0-9_.\-/]*|api/openapi/[A-Za-z0-9_.\-]+\.yaml)?$")


class Handler(SimpleHTTPRequestHandler):
    def do_GET(self):  # noqa: N802
        path = self.path.split("?", 1)[0]
        if path == "/":
            self.send_response(302)
            self.send_header("Location", "/api-explorer/index.html")
            self.end_headers()
            return
        if ".." in path or not ALLOWED.match(path):
            self.send_error(404)
            return
        super().do_GET()

    def log_message(self, fmt, *args):  # quiet
        pass


def make_server(port: int, root: Path = ROOT) -> ThreadingHTTPServer:
    return ThreadingHTTPServer(("127.0.0.1", port), functools.partial(Handler, directory=str(root)))


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8088)
    a = ap.parse_args(argv)
    srv = make_server(a.port)
    print(f"API explorer: http://localhost:{a.port}/api-explorer/index.html  (Ctrl+C to stop)")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    return 0


if __name__ == "__main__":
    sys.exit(main())
