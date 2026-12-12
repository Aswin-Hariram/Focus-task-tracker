"""Serve the Focus update notice while the application port is available."""
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

root = Path(sys.argv[2])
page = (root / "maintenance.html").read_bytes()
assets = {
    "/images/auth/" + name: (root / "images/auth" / name).read_bytes()
    for name in ("focus-logo.svg", "maintenance.svg", "maintenance-background.svg")
}


class Notice(BaseHTTPRequestHandler):
    def respond(self):
        asset = assets.get(urlsplit(self.path).path)
        body = page if asset is None else asset
        self.send_response(503 if asset is None else 200)
        self.send_header("Content-Type", "text/html; charset=utf-8" if asset is None else "image/svg+xml")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        if asset is None:
            self.send_header("Retry-After", "5")
            self.send_header("X-Focus-Maintenance", "1")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    do_GET = do_HEAD = do_POST = respond


with ThreadingHTTPServer(("", int(sys.argv[1])), Notice) as server:
    server.serve_forever()
