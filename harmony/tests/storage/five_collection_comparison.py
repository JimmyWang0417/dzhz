#!/usr/bin/env python3
"""Offline comparison. FileStore-style snapshots vs SQLite with durable commits.

The SQL here is a test fixture, independent of the production RowDocuments layout.
Each backend receives the same synthetic inputs and each observed result is compared.
Run directly with Python 3. No external dependencies or account data.
"""

import json
import os
from pathlib import Path
import sqlite3
import statistics
import tempfile
import time


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


class FileSnapshot:
    def __init__(self, path):
        self.path = path
        self.data = self.load()
        self.writes = self.bytes = 0

    def load(self):
        return json.loads(self.path.read_bytes()) if self.path.exists() else {}

    def read(self, key, *, fresh=False):
        if fresh:
            self.data = self.load()
        return json.loads(self.data[key]) if key in self.data else []

    def change(self, key, apply, *, fresh=False):
        current = self.read(key, fresh=fresh)
        next_value = apply(current)
        if next_value == current:
            return
        updated = dict(self.data, **{key: encode(next_value)})
        payload = encode(updated).encode()
        stage = self.path.with_suffix(".new")
        with stage.open("wb") as stream:
            stream.write(payload)
            stream.flush()
            os.fsync(stream.fileno())
        stage.replace(self.path)
        self.data = updated
        self.writes += 1
        self.bytes += len(payload)


class SqliteFixture:
    def __init__(self, path):
        self.db = sqlite3.connect(path)
        mode = os.environ.get("DZHZ_COMPARISON_JOURNAL", "DELETE").upper()
        if mode not in {"DELETE", "WAL"}:
            raise ValueError("DZHZ_COMPARISON_JOURNAL must be DELETE or WAL")
        assert self.db.execute(f"PRAGMA journal_mode={mode}").fetchone()[0] == mode.lower()
        self.db.execute("PRAGMA synchronous=FULL")
        self.db.executescript("""
            CREATE TABLE IF NOT EXISTS snapshots(
                namespace TEXT, position INTEGER, value TEXT NOT NULL,
                PRIMARY KEY(namespace, position)
            ) WITHOUT ROWID;
            CREATE TABLE IF NOT EXISTS history(
                uri TEXT PRIMARY KEY, saved_at INTEGER NOT NULL, order_id INTEGER NOT NULL,
                value TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS history_order ON history(saved_at DESC, order_id DESC);
        """)

    def read(self, key, *, fresh=False):
        return [json.loads(value) for (value,) in self.db.execute(
            "SELECT value FROM snapshots WHERE namespace=? ORDER BY position", (key,)
        )]

    def replace(self, key, rows):
        with self.db:
            self.db.execute(
                "DELETE FROM snapshots WHERE namespace=? AND position>=?", (key, len(rows))
            )
            self.db.executemany(
                """INSERT INTO snapshots VALUES (?, ?, ?)
                ON CONFLICT(namespace, position) DO UPDATE SET value=excluded.value
                WHERE snapshots.value <> excluded.value""",
                ((key, index, encode(row)) for index, row in enumerate(rows)),
            )

    def history(self):
        return [json.loads(value) for (value,) in self.db.execute(
            "SELECT value FROM history ORDER BY saved_at DESC, order_id DESC"
        )]

    def contains(self, uri):
        row = self.db.execute("SELECT value FROM history WHERE uri=?", (uri,)).fetchone()
        return row is not None and json.loads(row[0])["uri"] == uri

    def record(self, row):
        with self.db:
            self.db.execute("""
                INSERT INTO history VALUES (?, ?, (SELECT COALESCE(MAX(order_id), 0) + 1 FROM history), ?)
                ON CONFLICT(uri) DO UPDATE SET saved_at=excluded.saved_at,
                    order_id=excluded.order_id, value=excluded.value
                WHERE history.value <> excluded.value OR EXISTS (
                    SELECT 1 FROM history AS newer WHERE newer.saved_at=excluded.saved_at
                        AND newer.order_id > history.order_id
                )
            """, (row["uri"], row["savedAt"], encode(row)))
            self.db.execute("""
                DELETE FROM history WHERE uri IN (
                    SELECT uri FROM history ORDER BY saved_at DESC, order_id DESC LIMIT -1 OFFSET 100
                )
            """)

    def delete(self, uris):
        with self.db:
            self.db.executemany("DELETE FROM history WHERE uri=?", ((uri,) for uri in uris))


def measured(samples, key, operation):
    start = time.perf_counter_ns()
    result = operation()
    samples.setdefault(key, []).append((time.perf_counter_ns() - start) / 1000)
    return result


def compare(samples, label, left, right, index):
    if index % 2:
        first = measured(samples, (label, "SQLite"), right)
        second = measured(samples, (label, "KV"), left)
    else:
        second = measured(samples, (label, "KV"), left)
        first = measured(samples, (label, "SQLite"), right)
    assert first == second, label


def exported(index, stamp):
    return dict(uri=f"file://docs/Download/教务附件-{index}.pdf", savedAt=stamp,
                name=f"教务附件-{index}.pdf", mimeType="application/pdf", size=1024 + index,
                category="zyxf", zyxfFileId=index)


def latest(row, current):
    rows = [row] + [old for old in current if old["uri"] != row["uri"]]
    return sorted(rows, key=lambda item: -item["savedAt"])[:100]


def history_workload(directory, count, samples):
    key = "exported_file_history"
    kv = FileSnapshot(directory / "history.json")
    db = SqliteFixture(directory / "history.db")
    baseline = [exported(index, index) for index in reversed(range(count))]
    kv.change(key, lambda _: baseline)

    def first_open():
        # Model one-time hydration from the old store with the stable original order.
        with db.db:
            db.db.executemany("INSERT INTO history VALUES (?, ?, ?, ?)", (
                (row["uri"], row["savedAt"], -index, encode(row))
                for index, row in enumerate(kv.read(key, fresh=True))
            ))
        return db.history()

    assert measured(samples, ("history migrate", "SQLite"), first_open) == baseline
    for index in range(1, 161):
        row = exported(index % count if index % 3 == 0 else count + index, count + index // 2)
        if index % 17 == 0:  # clock rollback must still replace the same URI
            row["savedAt"] = 0
        compare(samples, "history contains",
                lambda: any(item["uri"] == row["uri"] for item in kv.read(key)),
                lambda: db.contains(row["uri"]), index)
        compare(samples, "history record",
                lambda: kv.change(key, lambda rows: latest(row, rows)),
                lambda: db.record(row), index)
        assert db.history() == kv.read(key)
        if index % 4 == 0:
            rows = kv.read(key)
            removed = {item["uri"] for item in rows[-2:]} | {exported(-1, 0)["uri"]}
            compare(samples, "history delete two",
                    lambda: kv.change(key, lambda rows: [r for r in rows if r["uri"] not in removed]),
                    lambda: db.delete(removed), index)
            assert db.history() == kv.read(key)
        compare(samples, "history list", lambda: kv.read(key), db.history, index)
    row_changes = db.db.total_changes
    db.db.close()
    reopened = SqliteFixture(directory / "history.db")
    try:
        assert reopened.history() == FileSnapshot(directory / "history.json").read(key)
        # Inject an abort in the middle of a mutation to verify the transaction retains the old rows.
        old = reopened.history()
        def should_fail(uri):
            return uri == old[-1]["uri"]

        reopened.db.create_function("should_fail", 1, should_fail)
        reopened.db.execute("""
            CREATE TRIGGER fail_record BEFORE DELETE ON history
            WHEN should_fail(OLD.uri) BEGIN
                SELECT RAISE(ABORT, 'injected failure');
            END
        """)
        try:
            reopened.delete([old[0]["uri"], old[-1]["uri"]])
        except sqlite3.IntegrityError:
            assert reopened.history() == old
        else:
            raise AssertionError("fault injection did not run")
    finally:
        reopened.db.close()
    return kv.writes, kv.bytes, row_changes


def course(index, version):
    return dict(courseName=f"课程 {index}", teacher="模拟教师", location=f"教室 {index + version}",
                courseCode=f"MOCK-{index // 3}", startSection=1, endSection=2,
                dayOfWeek=index % 5 + 1, weekBits="1111111111110000")


def exam(index, version):
    return dict(courseName=f"课程 {index}", courseCode=f"MOCK-{index // 2}", examDate="2027-01-05",
                examTime="09:00-11:00", location=f"考场 {index + version}", seatNumber=str(index))


def snapshot_values(kind, tick):
    if kind == "timetable":
        return [dict(stamp=tick, raw=[course(i, tick if i < 12 else 0) for i in range(160)],
                     optimized=[course(i, tick if i < 12 else 0) for i in range(150)])]
    if kind == "exams":
        return [dict(stamp=tick)] + [exam(i, tick if i == 3 else 0) for i in range(12)]
    if kind == "notice":
        offset = tick // 4
        seen = [f"https://example.invalid/notice/{i}" for i in range(offset, offset + 300)]
        return [dict(sources=["JWC", "OA"], baselined=["JWC", "OA"], stamp=tick,
                     dates={"JWC": "2026-12-19", "OA": "2026-12-18"})] + seen
    if tick % 2 == 1:
        return []
    return [dict(kind="course", id=f"MOCK-{tick // 2}", term="2026-2027-1",
                 before="false", attempt=f"attempt-{tick // 2}")]


def snapshot_workload(directory, kind, samples, *, separate_timetable_writes=False):
    kv = FileSnapshot(directory / f"{kind}.json")
    db = SqliteFixture(directory / f"{kind}.db")
    fresh = kind == "notice"
    label = "timetable separate KV" if separate_timetable_writes else kind
    try:
        # For timetable, put course rows into separate SQL rows, retaining raw and
        # optimized order via their respective lengths. The write is still one batch.
        def rows(value):
            if kind != "timetable":
                return value
            snapshot = value[0]
            return [dict(stamp=snapshot["stamp"], rawCount=len(snapshot["raw"]))] + snapshot["raw"] + snapshot["optimized"]

        def load():
            result = db.read(kind)
            if kind != "timetable":
                return result
            meta, *courses = result
            count = meta["rawCount"]
            return [dict(stamp=meta["stamp"], raw=courses[:count], optimized=courses[count:])]

        def write_file(value):
            if separate_timetable_writes:
                snapshot = value[0]
                kv.change("raw", lambda _: [snapshot["stamp"], *snapshot["raw"]])
                kv.change("optimized", lambda _: [snapshot["stamp"], *snapshot["optimized"]])
            else:
                kv.change(kind, lambda _: value, fresh=fresh)

        def read_file():
            if separate_timetable_writes:
                stamp, *raw = kv.read("raw")
                optimized_stamp, *optimized = kv.read("optimized")
                assert stamp == optimized_stamp
                return [dict(stamp=stamp, raw=raw, optimized=optimized)]
            return kv.read(kind, fresh=fresh)

        for tick in range(80):
            value = snapshot_values(kind, tick)
            compare(samples, label + " update", lambda: write_file(value),
                    lambda: db.replace(kind, rows(value)), tick)
            compare(samples, label + " read", read_file, load, tick)
        return kv.writes, kv.bytes, db.db.total_changes
    finally:
        db.db.close()


def report(samples):
    for label in dict.fromkeys(name for name, _ in samples):
        results = []
        for backend in ("KV", "SQLite"):
            values = sorted(samples.get((label, backend), []))
            if values:
                p95 = values[(len(values) * 95 + 99) // 100 - 1]
                results.append(f"{backend} n={len(values)} p50/p95={statistics.median(values):.0f}/{p95:.0f} µs")
        print(f"{label:22} " + " | ".join(results))


def main():
    mode = os.environ.get("DZHZ_COMPARISON_JOURNAL", "DELETE").upper()
    print(f"SQLite {sqlite3.sqlite_version}, journal={mode}, FULL sync")
    for count in (10, 100):
        samples = {}
        writes = byte_count = row_changes = 0
        for _ in range(3):
            with tempfile.TemporaryDirectory(dir=os.environ.get("DZHZ_COMPARISON_DIR")) as path:
                count_writes, count_bytes, count_rows = history_workload(Path(path), count, samples)
                writes += count_writes
                byte_count += count_bytes
                row_changes += count_rows
        print(f"\nHistory, {count} starting records. KV {writes} commits, {byte_count} application bytes. "
              f"SQLite {row_changes} changed rows including seed.")
        report(samples)
    samples = {}
    for kind in ("timetable", "exams", "notice", "sports"):
        with tempfile.TemporaryDirectory(dir=os.environ.get("DZHZ_COMPARISON_DIR")) as path:
            writes, byte_count, row_changes = snapshot_workload(Path(path), kind, samples)
        print(f"{kind}: KV {writes} commits, {byte_count} application bytes. SQLite {row_changes} changed rows.")
    with tempfile.TemporaryDirectory(dir=os.environ.get("DZHZ_COMPARISON_DIR")) as path:
        writes, byte_count, row_changes = snapshot_workload(
            Path(path), "timetable", samples, separate_timetable_writes=True
        )
    print(f"timetable separate KV: KV {writes} commits, {byte_count} application bytes. "
          f"SQLite {row_changes} changed rows.")
    report(samples)


if __name__ == "__main__":
    main()
