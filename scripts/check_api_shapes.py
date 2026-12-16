#!/usr/bin/env python3
"""openSenseMap / Photon / Nominatim API shape canary for BoxViewer.

The app parses third-party responses with tolerant adapters, but tolerance
can hide server-side drift (e.g. 2026-12: list endpoints switched from
`_id` to `id`, history timestamps switched from `createdAt` to `time`).
Run this before a release — or daily via `.github/workflows/api-canary.yml` —
to catch the next drift early::

    python3 scripts/check_api_shapes.py

Exit code 0 = all assumptions hold (or some services were unreachable and
skipped — see below); 1 = a reachable service changed shape; 2 is no longer
used. Pure stdlib (urllib + json + time), no dependencies.

Design rule: transport problems (timeouts, 5xx, 429, undecodable bodies) are
*transient* — retried, then skipped with a `[SKIP]` note, never an issue.
Only a successfully-returned response with the wrong shape counts as drift,
because openSenseMap is flaky and downtime must not page anyone.

Nominatim calls respect the usage policy (valid User-Agent with contact,
1 request/second pacing); the whole run issues ~8 requests.
"""

import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "https://api.opensensemap.org"
UA = "BoxViewer-shape-canary (contact: nichu42@42bit.email)"
FAILURES: list[str] = []
SKIPPED: list[str] = []
REQUEST_TIMEOUT = 20
RETRY_DELAYS = (3, 8)  # sleeps between the 3 attempts of each request


class TransientError(Exception):
    """The service didn't answer properly (down/flaky) — skip, don't alert."""


def get_text(url: str) -> str:
    """GET raw UTF-8 text with retries."""
    last: Exception | None = None
    for attempt in range(len(RETRY_DELAYS) + 1):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=REQUEST_TIMEOUT) as resp:
                return resp.read().decode()
        except urllib.error.HTTPError as e:
            if e.code == 429 or 500 <= e.code < 600:
                last = TransientError(f"HTTP {e.code} from {url}")
            else:
                raise ValueError(f"HTTP {e.code} from {url}") from e
        except Exception as e:  # URLError, TimeoutError, socket errors, ...
            last = TransientError(f"{type(e).__name__} for {url}: {e}")
        if attempt < len(RETRY_DELAYS):
            time.sleep(RETRY_DELAYS[attempt])
    raise last  # type: ignore[misc]


def get(url: str):
    """GET + JSON decode with retries.

    Raises TransientError when the service is unreachable, rate-limiting,
    erroring, or returning undecodable bodies. Raises ValueError when the
    server answered with a client error — an endpoint that vanished is drift.
    """
    body = get_text(url)
    try:
        return json.loads(body)
    except json.JSONDecodeError as e:
        raise TransientError(f"undecodable body from {url}: {e}") from e


def get_osm(path: str):
    return get(BASE + path)


def get_osm_text(path: str) -> str:
    return get_text(BASE + path)


def check(name: str, condition: bool, detail: str = "") -> None:
    status = "ok" if condition else "FAIL"
    print(f"[{status}] {name}" + (f": {detail}" if detail and not condition else ""))
    if not condition:
        FAILURES.append(name + (f" ({detail})" if detail else ""))


def main() -> int:
    for name, fn in (
        ("openSenseMap", check_opensensemap),
        ("Photon", check_photon),
        ("Nominatim", check_nominatim),
    ):
        try:
            fn()
        except TransientError as e:
            # Service down or flaky: skip it, don't alert. Uptime is watched
            # elsewhere; this canary only fires on shape drift.
            SKIPPED.append(f"{name} skipped ({e})")
            print(f"[SKIP] {name}: {e}")
        except ValueError as e:
            # The server answered with a client error (e.g. 404): an endpoint
            # that vanished is drift, not downtime.
            FAILURES.append(f"{name}: {e}")
            print(f"[FAIL] {name}: {e}")

    print()
    if SKIPPED and not FAILURES:
        print("Services skipped (no shape verdict possible):")
        for s in SKIPPED:
            print(f"  - {s}")
    if FAILURES:
        print(f"{len(FAILURES)} assumption(s) violated:")
        for f in FAILURES:
            print(f"  - {f}")
        return 1
    if SKIPPED:
        print("No shape violations in the services that answered.")
    else:
        print("All API shape assumptions hold.")
    return 0


def check_opensensemap() -> None:
    print("== openSenseMap ==")
    # 1. Compact list shape: GET /boxes?near=...
    # NOTE: API expects near=lat,lon (verified live 2026-12-09:
    # near=50.14,8.75 finds Hanau, near=8.75,50.14 finds nothing).
    # App always passes limit=20 (new API defaults to 5, max 20).
    near = get_osm("/boxes?near=52.5,13.4&maxDistance=25000&limit=20")
    check("near returns a non-empty list", isinstance(near, list) and len(near) > 0,
          f"got {type(near).__name__} len={len(near) if isinstance(near, list) else '?'}")
    if isinstance(near, list) and near:
        first = near[0]
        check("list item has id or _id", "id" in first or "_id" in first,
              f"keys={sorted(first.keys())}")
        check("list item has numeric longitude/latitude",
              isinstance(first.get("longitude"), (int, float))
              and isinstance(first.get("latitude"), (int, float)),
              f"keys={sorted(first.keys())}")

    # 2. Compact list shape: GET /boxes?name=...
    by_name = get_osm("/boxes?name=Berlin&limit=20")
    check("name search returns a non-empty list", isinstance(by_name, list) and len(by_name) > 0)
    if isinstance(by_name, list) and by_name:
        check("name item has id or _id", "id" in by_name[0] or "_id" in by_name[0])

    # 3. Detail shape: GET /boxes/{id} (use an id from the live list).
    box_id = (near[0].get("id") or near[0].get("_id")) if isinstance(near, list) and near else None
    if box_id:
        detail = get_osm(f"/boxes/{box_id}")
        check("detail has _id", "_id" in detail, f"keys={sorted(detail.keys())}")
        check("detail has currentLocation with coordinates",
              isinstance(detail.get("currentLocation"), dict)
              and isinstance(detail["currentLocation"].get("coordinates"), list))
        sensors = detail.get("sensors")
        check("detail has sensors list", isinstance(sensors, list) and len(sensors) > 0)
        if isinstance(sensors, list) and sensors:
            s0 = sensors[0]
            check("sensor has _id", "_id" in s0, f"keys={sorted(s0.keys())}")
            lm = s0.get("lastMeasurement")
            check("sensor lastMeasurement is null or has value+createdAt",
                  lm is None or (isinstance(lm, dict) and "value" in lm and "createdAt" in lm),
                  f"lastMeasurement={str(lm)[:160]}")

    # 4. History shape: GET /boxes/{id}/data/{sensor}.
    if box_id:
        # Find any box with at least one sensor that has recent data is not
        # guaranteed; use Berlin Steglitz, historically stable.
        hist_box = "5cd9440aff898b001a3ba6c0"
        hist = get_osm(f"/boxes/{hist_box}/data/5cd9440aff898b001a3ba6c1?limit=2&format=json")
        check("history returns a non-empty list", isinstance(hist, list) and len(hist) > 0,
              f"got {str(hist)[:160]}")
        if isinstance(hist, list) and hist:
            h0 = hist[0]
            check("history item has value + time/createdAt",
                  "value" in h0 and ("time" in h0 or "createdAt" in h0),
                  f"keys={sorted(h0.keys())}")

    # 4b. Bulk window shape: GET /boxes/data must honor fromDate/toDate
    # (the trend page depends on it; verified live 2026-12-16 — the
    # single-sensor endpoint silently truncates at 10000 points instead).
    from datetime import datetime, timedelta, timezone
    now = datetime.now(timezone.utc)
    win_from = (now - timedelta(hours=2)).strftime("%Y-%m-%dT%H:%M:%SZ")
    win_to = now.strftime("%Y-%m-%dT%H:%M:%SZ")
    bulk = get_osm(
        f"/boxes/data?boxid={hist_box}&phenomenon=Temperatur"
        f"&fromDate={win_from}&toDate={win_to}&format=json"
    )
    check("bulk /boxes/data returns a list", isinstance(bulk, list),
          f"got {type(bulk).__name__} {str(bulk)[:160]}")
    if isinstance(bulk, list) and bulk:
        check("bulk item has sensorId+createdAt+value",
              all(k in bulk[0] for k in ("sensorId", "createdAt", "value")),
              f"keys={sorted(bulk[0].keys())}")
        def parse_iso(s):
            return datetime.fromisoformat(str(s).replace("Z", "+00:00"))

        try:
            lo = min(parse_iso(p["createdAt"]) for p in bulk)
            hi = max(parse_iso(p["createdAt"]) for p in bulk)
            from_dt = parse_iso(win_from) - timedelta(minutes=1)
            to_dt = parse_iso(win_to) + timedelta(minutes=1)
            check("bulk honors the 2h window", lo >= from_dt and hi <= to_dt,
                  f"window {win_from}..{win_to}, got {lo}..{hi} (n={len(bulk)})")
        except Exception as e:
            check("bulk createdAt parses as ISO timestamps", False, f"parse error: {e}")

    # 4c. Bulk CSV shape: the app streams format=csv (sensorId,createdAt,value,...).
    bulk_csv = get_osm_text(
        f"/boxes/data?boxid={hist_box}&phenomenon=Temperatur"
        f"&fromDate={win_from}&toDate={win_to}&format=csv"
    )
    csv_lines = [line.strip() for line in bulk_csv.splitlines() if line.strip()]
    check("bulk /boxes/data CSV has sensorId,createdAt,value header",
          bool(csv_lines) and csv_lines[0].startswith("sensorId,createdAt,value"),
          f"header={csv_lines[0][:120] if csv_lines else '<empty>'}")

    # 5. Stats shape.
    stats_human = get_osm("/stats?human=true")
    check("stats?human=true returns 3 strings",
          isinstance(stats_human, list) and len(stats_human) == 3
          and all(isinstance(x, str) for x in stats_human),
          f"got {str(stats_human)[:160]}")
    stats_raw = get_osm("/stats")
    check("stats returns 3 numbers-or-strings",
          isinstance(stats_raw, list) and len(stats_raw) == 3
          and all(isinstance(x, (int, float, str)) for x in stats_raw),
          f"got {str(stats_raw)[:160]}")


def check_photon() -> None:
    print("== Photon (komoot) ==")
    q = urllib.parse.quote("Berlin")
    fwd = get(f"https://photon.komoot.io/api/?q={q}&limit=1&lang=en")
    features = fwd.get("features") if isinstance(fwd, dict) else None
    check("photon forward returns features", isinstance(features, list) and len(features) > 0,
          f"got {str(fwd)[:160]}")
    if isinstance(features, list) and features:
        f0 = features[0]
        coords = (f0.get("geometry") or {}).get("coordinates")
        check("photon feature has numeric lon/lat coordinates",
              isinstance(coords, list) and len(coords) >= 2
              and isinstance(coords[0], (int, float)) and isinstance(coords[1], (int, float)),
              f"keys={sorted(f0.keys()) if isinstance(f0, dict) else '?'}")
        props = f0.get("properties") or {}
        check("photon properties have name/country",
              "name" in props and ("country" in props or "countrycode" in props),
              f"props={sorted(props.keys())}")

    rev = get("https://photon.komoot.io/reverse?lon=13.4&lat=52.5&lang=en")
    rev_features = rev.get("features") if isinstance(rev, dict) else None
    check("photon reverse returns features", isinstance(rev_features, list) and len(rev_features) > 0,
          f"got {str(rev)[:160]}")


def check_nominatim() -> None:
    # Usage policy: valid User-Agent (set globally above) and <= 1 req/s.
    print("== Nominatim ==")
    q = urllib.parse.quote("Berlin")
    time.sleep(1.5)
    fwd = get(f"https://nominatim.openstreetmap.org/search?q={q}&format=json&limit=1&accept-language=en")
    check("nominatim forward returns a non-empty list", isinstance(fwd, list) and len(fwd) > 0,
          f"got {str(fwd)[:160]}")
    if isinstance(fwd, list) and fwd:
        n0 = fwd[0]
        try:
            lat = float(n0.get("lat", "nan"))
            lon = float(n0.get("lon", "nan"))
            coords_ok = lat == lat and lon == lon  # reject NaN
        except (TypeError, ValueError):
            coords_ok = False
        check("nominatim item has display_name + numeric-coercible lat/lon",
              isinstance(n0.get("display_name"), str) and bool(n0.get("display_name")) and coords_ok,
              f"keys={sorted(n0.keys())}")

    time.sleep(1.5)
    rev = get("https://nominatim.openstreetmap.org/reverse?lat=52.5&lon=13.4&format=json&accept-language=en")
    addr = rev.get("address") if isinstance(rev, dict) else None
    check("nominatim reverse returns address object",
          isinstance(addr, dict) and ("country" in addr or "country_code" in addr),
          f"got {str(rev)[:200]}")


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Exception as e:  # network down etc. — loud, not silent
        print(f"[FAIL] canary could not run: {e!r}")
        sys.exit(2)
