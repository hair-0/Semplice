"""Run Room's exported schema and list queries on synthetic data in host SQLite."""
from pathlib import Path
import json
import re
import sqlite3
from statistics import median
from time import perf_counter

ROOT = Path(__file__).resolve().parents[1] / "app"
SCHEMA = max(ROOT.glob("schemas/*/*.json"), key=lambda p: int(p.stem))
DAO = (ROOT.parent / "core/library/src/main/java/app/semplice/player/library/LibraryDao.kt").read_text()


def constant(name):
    return DAO.split('const val ' + name + ' = """', 1)[1].split('"""', 1)[0]


def indexed_pages(db, size):
    """Use Room's exact statements and fail if an ORDER BY needs temporary storage."""
    for order in ("TITLE", "ARTIST", "RECENT"):
        clause = re.search(rf'const val INDEXED_{order} = "([^"]+)"', DAO)[1]
        query = f"SELECT * {clause} LIMIT 64 OFFSET :offset"
        plan = [row[3] for row in db.execute("EXPLAIN QUERY PLAN " + query, {"offset": 0})]
        assert not any("TEMP B-TREE" in step for step in plan), (order, plan)
        ids = list(range(size))
        if order == "ARTIST":
            ids.sort(key=lambda i: (i % 701, i))
        elif order == "RECENT":
            ids.reverse()
        for label, offset in [("first", 0), ("last", size - 64)]:
            times = []
            for _ in range(5):
                start = perf_counter()
                rows = db.execute(query, {"offset": offset}).fetchall()
                times.append((perf_counter() - start) * 1000)
                assert [int(row[0]) for row in rows] == ids[offset:offset + 64]
            print(f"{size:>6} {order:6} {label:5} median {median(times):6.2f} ms, {len(rows)} rows")
        actual = [int(row[0]) for row in db.execute("SELECT id " + clause)]
        assert actual == ids
        rank = constant("RANK_" + order)
        timings = []
        for index in [0, 1, size // 2, size - 2, size - 1]:
            start = perf_counter()
            found = db.execute(rank, {"id": str(ids[index])}).fetchone()
            timings.append((perf_counter() - start) * 1000)
            assert found == (index,), (order, index, found)
        assert db.execute(rank, {"id": "missing"}).fetchone() is None
        print(f"{size:>6} {order:6} rank  median {median(timings):6.2f} ms, 1 row")


def exercise(size):
    db = sqlite3.connect(":memory:")
    for entity in json.loads(SCHEMA.read_text())["database"]["entities"]:
        for item in [entity, *entity.get("indices", [])]:
            db.execute(item["createSql"].replace("${TABLE_NAME}", entity["tableName"]))
    db.execute("PRAGMA temp_store=MEMORY")
    insert = """INSERT INTO tracks(id, uri, ownedByApp, title, artist, album, albumKey,
                 folderKey, folder, durationMs, dateAdded, dateModified, size, available,
                 searchKey, titleSort, artistSort)
                VALUES (?, ?, 0, ?, ?, ?, ?, 'root', 'demo', 120000, ?, ?, 256000, 1, ?, ?, ?)"""

    def song(i):
        title = f"Song {i:06}"
        artist = f"Artist {i % 701:03}"
        album = f"Collection {i // 10}"
        return (str(i), f"content://demo/{i}", title, artist, album, album, i, i,
                title.lower(), title.lower(), artist.lower())

    with db:
        db.executemany(insert, map(song, range(size)))
    assert db.execute("PRAGMA quick_check").fetchone() == ("ok",)
    indexed_pages(db, size)
    query = "SELECT tracks.* " + constant("TRACKS_FROM") + constant("TRACK_ORDER")
    query += " LIMIT 64 OFFSET :offset"
    for label, pattern, offset in [("first", "", 0), ("last", "", size - 64),
                                    ("filter", "%Song 000042%", 0)]:
        params = dict(scope="SONGS", kind="ALL", key="", pattern=pattern, sort="TITLE", offset=offset)
        times = []
        for _ in range(5):
            start = perf_counter()
            result = db.execute(query, params).fetchall()
            times.append((perf_counter() - start) * 1000)
            ids = [int(row[0]) for row in result]
            assert ids == ([42] if pattern else list(range(offset, offset + 64)))
        print(f"{size:>6} ranked {label:<5} median {median(times):6.1f} ms, {len(ids)} rows")
    ids = set()
    cursor = ""
    sql = re.search(r'@Query\("(SELECT \* FROM tracks WHERE id > :after ORDER BY id LIMIT \d+)"', DAO)[1]
    while batch := db.execute(sql, {"after": cursor}).fetchall():
        assert not ids.intersection(row[0] for row in batch)
        ids.update(row[0] for row in batch)
        cursor = batch[-1][0]
    assert ids == set(map(str, range(size)))
    db.close()


if __name__ == "__main__":
    print(f"Host SQLite {sqlite3.sqlite_version}, Room schema {SCHEMA.stem}")
    for count in [10000, 50000]:
        exercise(count)
