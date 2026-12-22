from contextlib import redirect_stdout
from io import BytesIO, StringIO
import json
from server import Handler, PAYLOADS


class InMemoryHandler(Handler):
    def setup(self):
        self.connection_id = next(ids)
        self.request_number = 0
        self.rfile = self.request
        self.connection = self.request
        self.wfile = output

    def finish(self):
        pass


def parse(response, size):
    header, body = response.split(b"\r\n\r\n", 1)
    assert header.startswith(b"HTTP/1.1 200 ")
    fields = dict(line.split(b": ", 1) for line in header.split(b"\r\n")[1:])
    assert int(fields[b"Content-Length"]) == size
    assert body[:size] == PAYLOADS[size]
    assert fields[b"Cache-Control"] == b"no-store"
    return fields, body[size:]


ids = iter(range(1, 10))
for size in PAYLOADS:
    for mode in ("fresh", "reuse"):
        request = (f"GET /bench/{mode}/{size} HTTP/1.1\r\nHost: fixture\r\n"
                   "Accept: */*\r\nAccept-Encoding: identity\r\n\r\n").encode()
        output = BytesIO()
        log = StringIO()
        with redirect_stdout(log):
            InMemoryHandler(BytesIO(request * 2), ("127.0.0.1", 0), None)
        evidence = [json.loads(line) for line in log.getvalue().splitlines()]
        assert [row["request"] for row in evidence] == ([1] if mode == "fresh" else [1, 2])
        for row in evidence:
            assert row["mode"] == mode and row["bytes"] == size
            assert row["accept"] == "*/*" and row["accept_encoding"] == "identity"
            assert row["tls"] is None and row["cipher"] is None
        first, tail = parse(output.getvalue(), size)
        if mode == "fresh":
            assert first[b"Connection"] == b"close"
            assert not tail
        else:
            second, tail = parse(tail, size)
            assert first[b"Connection"] == b"keep-alive"
            assert first[b"X-Bench-Connection"] == second[b"X-Bench-Connection"]
            assert second[b"X-Bench-Request"] == b"2"
            assert not tail
print("In-memory HTTP fixture checks passed")
