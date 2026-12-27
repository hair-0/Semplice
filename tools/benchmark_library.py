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


def listening_pages(db, size):
    """Exercise the actual Room ranking SQL, including names retained after a track disappears."""
    source = (ROOT / "src/main/java/app/semplice/player/data/Listening.kt").read_text()
    query = re.search(r'@Query\("""(WITH totals AS \(.*?)"""\)\s+fun rankings\(', source, re.S)[1]

    with db:
        db.execute("""WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM n WHERE i+1 < :rows)
            INSERT INTO listening_days(roundId, day, mediaId, title, artist, album, elapsed, plays)
            SELECT 'round'||i, (i*97)%365, ''||(i%:size), 'Past '||i, 'Artist', 'Album', 10000+i, i%7
            FROM n""", {"rows": 3 * size, "size": size})
        db.execute("UPDATE tracks SET available=0 WHERE CAST(id AS INTEGER)%5=0")

    # A separate reference rollup includes the full set but does not use the paged Room query.
    for label, first, by_plays in (("week", 358, True), ("all", 0, False)):
        reference = db.execute("""SELECT mediaId, SUM(elapsed), SUM(plays) FROM listening_days
            WHERE day BETWEEN ? AND 364 GROUP BY mediaId""", (first,)).fetchall()
        def expected(row):
            media_id, duration, plays = row
            i = int(media_id)
            latest = max(range(i, 3 * size, size), key=lambda n: ((n * 97) % 365, n))
            title = f"Song {i:06}" if i % 5 else f"Past {latest}"
            return title, duration, plays, media_id, media_id
        rows = sorted(map(expected, reference), key=lambda r: (-r[2 if by_plays else 1], r[0], r[4]))
        for offset in (0, len(rows) - 10):
            params = dict(since=first, through=364, groupBy="title", plays=by_plays, pageSize=51, pageOffset=offset)
            plan = [r[3] for r in db.execute("EXPLAIN QUERY PLAN " + query, params)]
            assert any("index_listening_days_mediaId_day" in r and "SEARCH" in r for r in plan), plan
            start = perf_counter()
            page = db.execute(query, params).fetchall()
            ms = (perf_counter() - start) * 1000
            assert page == rows[offset:offset + 51], (label, offset, page[:1], rows[offset:offset + 1])
            print(f"{3 * size:>6} listens {label:<4} offset {offset:>5} {ms:6.1f} ms, {len(page)} rows")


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
    listening_pages(db, size)
    db.close()


if __name__ == "__main__":
    print(f"Host SQLite {sqlite3.sqlite_version}, Room schema {SCHEMA.stem}")
    for count in [10000, 50000]:
        exercise(count)
