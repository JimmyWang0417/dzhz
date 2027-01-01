"""Controlled HTTP/1.1 fixture. Defaults to loopback and emits no timings."""
import argparse
import itertools
import json
import ssl
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PAYLOADS = {size: bytes(range(256)) * (size // 256)
            for size in (4096, 1048576)}
CONNECTIONS = itertools.count(1)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def setup(self):
        super().setup()
        self.connection_id = next(CONNECTIONS)
        self.request_number = 0

    def do_GET(self):
        _, _, mode, size = (self.path.split("/") + [""] * 4)[:4]
        if self.path != f"/bench/{mode}/{size}" or mode not in ("fresh", "reuse") or size not in ("4096", "1048576"):
            self.send_error(404)
            return
        body = PAYLOADS[int(size)]
        self.request_number += 1
        self.close_connection = self.close_connection or mode == "fresh"
        tls = isinstance(self.connection, ssl.SSLSocket)
        metadata = {
            "connection": self.connection_id,
            "request": self.request_number,
            "http": self.request_version,
            "tls": self.connection.version() if tls else None,
            "cipher": self.connection.cipher()[0] if tls else None,
            "session_resumed": self.connection.session_reused if tls else False,
            "bytes": len(body),
            "mode": mode,
            "accept": self.headers.get("Accept"),
            "accept_encoding": self.headers.get("Accept-Encoding"),
        }
        self.send_response(200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Bench-Connection", str(self.connection_id))
        self.send_header("X-Bench-Request", str(self.request_number))
        self.send_header("Connection", "close" if self.close_connection else "keep-alive")
        self.end_headers()
        self.wfile.write(body)
        print(json.dumps(metadata), flush=True)

    def log_message(self, *_args):
        pass


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--bind", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8443)
    parser.add_argument("--cert")
    parser.add_argument("--key")
    args = parser.parse_args()
    if bool(args.cert) != bool(args.key):
        parser.error("supply both a synthetic test certificate and its key")
    with ThreadingHTTPServer((args.bind, args.port), Handler) as server:
        if args.cert:
            context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            context.minimum_version = ssl.TLSVersion.TLSv1_3
            context.maximum_version = ssl.TLSVersion.TLSv1_3
            context.num_tickets = 0
            context.set_alpn_protocols(["http/1.1"])
            context.load_cert_chain(args.cert, args.key)
            server.socket = context.wrap_socket(server.socket, server_side=True)
        server.serve_forever()


if __name__ == "__main__":
    main()
