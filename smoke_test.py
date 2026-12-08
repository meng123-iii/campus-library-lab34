"""Integration checks through Nginx, the Java API and the configured openGauss database."""

import argparse
import concurrent.futures
import json
import subprocess
import sys
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen


def expect(condition, message):
    if not condition:
        raise AssertionError(message)


def run(base, recreate_database):
    def request(path, payload=None, expected=200):
        options = {}
        if payload is not None:
            options = {"data": json.dumps(payload).encode(), "headers": {"Content-Type": "application/json"}}
        try:
            response = urlopen(Request(base + "/api/" + path, **options), timeout=12)
        except HTTPError as error:
            response = error
        with response:
            body = json.load(response)
            codes = expected if isinstance(expected, tuple) else (expected,)
            expect(response.status in codes, f"{path} returned {response.status}, expected {codes}: {body}")
            return response.status, body

    def catalog(**params):
        return request("catalog?" + urlencode(params))[1]

    def stock(book_id):
        return next(book["availableStock"] for book in catalog()["books"] if book["id"] == book_id)

    def borrow(book_id, reader_id, expected=201):
        return request("loans", {"bookId": book_id, "readerId": reader_id}, expected)

    def give_back(loan_id, expected=200):
        return request(f"loans/{loan_id}/return", {}, expected)

    version = request("health")[1]["databaseVersion"]
    expect("opengauss" in version.lower(), f"Expected openGauss: {version}")
    print("PASS: Nginx -> Java -> openGauss", flush=True)
    book, = catalog(q="设计中的设计")["books"]
    expect(book["category"] == "艺术设计", "Unexpected category")
    expect(catalog(category="艺术设计", available="true")["books"] == [book], "Filtering failed")
    expect(not catalog(q="没有符合的馆藏")["books"], "Empty search result expected")
    book_id = book["id"]
    expect(stock(book_id) == 2, "Start with both copies of 设计中的设计 available.")
    reader_a, reader_b, reader_c = [x["id"] for x in request("readers")[1]]
    expect(request("loans?status=overdue")[1]["loans"], "Missing the seeded overdue loan")
    print("PASS: catalog, filters, readers and overdue records", flush=True)

    created = set()
    try:
        request("loans", {"bookId": "1", "readerId": reader_a}, 400)
        borrow(2147483647, reader_a, 404)
        first = borrow(book_id, reader_a)[1]["id"]
        created.add(first)
        expect(stock(book_id) == 1, "Borrow did not decrease stock")
        borrow(book_id, reader_a, 409)
        expect(stock(book_id) == 1, "Duplicate attempt changed stock")

        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            futures = [pool.submit(borrow, book_id, reader, (201, 409)) for reader in (reader_b, reader_c)]
            results = [future.result() for future in futures]
        created.update(result["id"] for status, result in results if status == 201)
        expect(sorted(status for status, _ in results) == [201, 409], f"Last-copy race: {results}")
        expect(stock(book_id) == 0, "Last-copy race changed stock incorrectly")
        print("PASS: validation, duplicate prevention and concurrent last-copy loan", flush=True)

        if recreate_database:
            project = Path(__file__).resolve().parent
            subprocess.run(["docker", "compose", "up", "-d", "--no-deps", "--force-recreate", "db"],
                           cwd=project, check=True)
            for attempt in range(90):
                try:
                    request("health")
                    break
                except (AssertionError, OSError, URLError, ValueError):
                    if attempt == 89:
                        raise
                    time.sleep(2)
            active = request("loans?status=active")[1]["loans"]
            expect(stock(book_id) == 0 and created.issubset({loan["id"] for loan in active}),
                   "Stock or active loans disappeared after database container recreation")
            print("PASS: stock and loans survived database container recreation", flush=True)

        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
            futures = [pool.submit(give_back, first, (200, 409)) for _ in range(2)]
            results = [future.result() for future in futures]
        expect(sorted(status for status, _ in results) == [200, 409], f"Return race: {results}")
        expect(stock(book_id) == 1, "A duplicate return changed stock")
        history = request("loans?status=returned")[1]["loans"]
        expect(any(loan["id"] == first and loan["returnedOn"] for loan in history), "Missing return history")
        print("PASS: returns, concurrent duplicate return, and history", flush=True)
    finally:
        for loan_id in created:
            give_back(loan_id, (200, 409))
    expect(stock(book_id) == 2, "Test did not restore stock")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://127.0.0.1:8080")
    parser.add_argument("--recreate-database", action="store_true",
                        help="Recreate the Compose db container, preserving its named volume.")
    args = parser.parse_args()
    try:
        run(args.url.rstrip("/"), args.recreate_database)
    except (AssertionError, OSError, ValueError, subprocess.CalledProcessError) as error:
        print("FAIL:", error, file=sys.stderr)
        sys.exit(1)
