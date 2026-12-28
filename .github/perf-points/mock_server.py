#!/usr/bin/env python3
"""Local HTTP/1.1 keep-alive mock server for reproducible Sofbus 24 measurements."""
import argparse
import http.server
import json
import os
import sqlite3
import sys
import threading
import time

CONN_COUNTER = 0
CONN_LOCK = threading.Lock()

# Minimal valid 1x1 JPEG (so UIL decodes a real Bitmap cleanly without error)
TINY_JPEG = bytes.fromhex(
    "ffd8ffe000104a46494600010101004800480000ffdb00430003020203020203030303"
    "04030304050805050404050a070706080c0a0c0c0b0a0b0b0d0e12100d0e110e0b0b10"
    "16101113141515150c0f171816141812141514ffc0000b080001000101011100ffc400"
    "14000100000000000000000000000000000009ffc40014100100000000000000000000"
    "000000000000ffda0008010100003f00d2cf20ffd9"
)

CONFIG_XML = b"""<?xml version="1.0" encoding="utf-8"?>
<configuration>
    <app_name>Sofbus 24</app_name>
    <version_code>60</version_code>
    <version_name>4.4.4</version_name>
    <sofbus24_db_version>136</sofbus24_db_version>
</configuration>
"""


def build_realistic_arrivals(db_path, stop_number=2327):
    db = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    rows = db.execute("""
        SELECT DISTINCT v.VEHI_NUMBER, v.VEHI_TYPE, v.VEHI_DIRECTION, v.VEHI_SKGT_EXT_ID, v.VEHI_SKGT_TYPE,
               (SELECT s2.STAT_SKGT_EXT_ID FROM SOF_VEST vest2 JOIN SOF_STAT s2 ON s2.PK_STAT_ID = vest2.FK_VEST_STAT_ID
                WHERE vest2.FK_VEST_VEHI_ID = v.PK_VEHI_ID AND vest2.VEST_DIRECTION = vest.VEST_DIRECTION
                ORDER BY vest2.PK_VEST_ID DESC LIMIT 1) as last_stop
        FROM SOF_STAT s
        JOIN SOF_VEST vest ON vest.FK_VEST_STAT_ID = s.PK_STAT_ID
        JOIN SOF_VEHI v ON v.PK_VEHI_ID = vest.FK_VEST_VEHI_ID
        WHERE s.STAT_NUMBER = ?
        ORDER BY v.VEHI_TYPE, v.VEHI_NUMBER
    """, (stop_number,)).fetchall()
    payload = {}
    for idx, (num, vtype, direction, ext_id, skgt_type, last_stop) in enumerate(rows):
        # 4 arrival times per line with realistic vehicle extras (matches daytime Hotel Pliska)
        details = []
        for k in range(4):
            details.append({
                "t": 2 + idx + k * 9,
                "ac": (idx + k) % 2 == 0,
                "wheelchairs": (idx + k) % 3 != 0,
                "bikes": k == 0 and idx % 3 == 0,
                "dd": False,
                "wifi": (idx + k) % 2 == 1,
            })
        payload[ext_id] = {
            "name": num,
            "last_stop": last_stop or "",
            "route_name": direction,
            "type": skgt_type,
            "ext_id": ext_id,
            "details": details,
        }
    return json.dumps(payload, ensure_ascii=False).encode("utf-8")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=18080)
    ap.add_argument("--db", default="sofbus24/src/main/assets/sofbus24.db")
    ap.add_argument("--arrivals-json", default="")
    ap.add_argument("--config-delay", type=float, default=0.0)
    ap.add_argument("--log", default="device-out/mock_server.log")
    args = ap.parse_args()

    if args.arrivals_json and os.path.exists(args.arrivals_json):
        arrivals_bytes = open(args.arrivals_json, "rb").read()
    else:
        arrivals_bytes = build_realistic_arrivals(args.db, 2327)

    envs_bytes = json.dumps({"env": "prod", "pad": "x" * 1500}).encode("utf-8")
    log_fp = open(args.log, "a", buffering=1)

    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def setup(self):
            global CONN_COUNTER
            super().setup()
            with CONN_LOCK:
                CONN_COUNTER += 1
                self.conn_id = CONN_COUNTER
            self.req_on_conn = 0

        def log_message(self, fmt, *a):
            pass

        def _record(self, method, status, body_len):
            self.req_on_conn += 1
            line = f"{time.monotonic():.3f} conn={self.conn_id} seq={self.req_on_conn} {method} {self.path} -> {status} ({body_len}B)\n"
            log_fp.write(line)

        def do_GET(self):
            if self.path.startswith("/bg/get-envs"):
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.send_header("Set-Cookie", "XSRF-TOKEN=mocktoken123; Path=/")
                self.send_header("Set-Cookie", "sofia_traffic_session=mocksess456; Path=/")
                self.send_header("Content-Length", str(len(envs_bytes)))
                self.end_headers()
                try:
                    self.wfile.write(envs_bytes)
                    self.wfile.flush()
                except BrokenPipeError:
                    pass
                self._record("GET", 200, len(envs_bytes))
            elif self.path.startswith("/configuration.xml"):
                if args.config_delay > 0:
                    time.sleep(args.config_delay)
                self.send_response(200)
                self.send_header("Content-Type", "application/xml")
                self.send_header("Content-Length", str(len(CONFIG_XML)))
                self.end_headers()
                self.wfile.write(CONFIG_XML)
                self._record("GET", 200, len(CONFIG_XML))
            elif self.path.startswith("/sv"):
                self.send_response(200)
                self.send_header("Content-Type", "image/jpeg")
                self.send_header("Content-Length", str(len(TINY_JPEG)))
                self.end_headers()
                self.wfile.write(TINY_JPEG)
                self._record("GET", 200, len(TINY_JPEG))
            else:
                self.send_response(404)
                self.send_header("Content-Length", "0")
                self.end_headers()
                self._record("GET", 404, 0)

        def do_POST(self):
            n = int(self.headers.get("Content-Length", "0"))
            if n > 0:
                self.rfile.read(n)
            if self.path.startswith("/bg/trip/getVirtualTable"):
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(arrivals_bytes)))
                self.end_headers()
                self.wfile.write(arrivals_bytes)
                self._record("POST", 200, len(arrivals_bytes))
            else:
                self.send_response(404)
                self.send_header("Content-Length", "0")
                self.end_headers()
                self._record("POST", 404, 0)

    srv = http.server.ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    print(f"mock_server listening on 127.0.0.1:{args.port} arrivals={len(arrivals_bytes)}B", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
