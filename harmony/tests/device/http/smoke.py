from http.client import HTTPConnection
from threading import Thread
from server import Handler, PAYLOADS, ThreadingHTTPServer

with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
    worker = Thread(target=server.serve_forever, daemon=True)
    worker.start()
    try:
        for size in PAYLOADS:
            for mode in ("fresh", "reuse"):
                client = HTTPConnection("127.0.0.1", server.server_port, timeout=3)
                seen = []
                for _ in range(2):
                    client.request("GET", f"/bench/{mode}/{size}")
                    response = client.getresponse()
                    assert response.status == 200
                    assert response.read() == PAYLOADS[size]
                    seen.append((response.getheader("X-Bench-Connection"),
                                 response.getheader("X-Bench-Request")))
                client.close()
                if mode == "fresh":
                    assert seen[0][0] != seen[1][0]
                    assert [item[1] for item in seen] == ["1", "1"]
                else:
                    assert seen[0][0] == seen[1][0]
                    assert [item[1] for item in seen] == ["1", "2"]
    finally:
        server.shutdown()
        worker.join()
print("Fixture smoke passed")
