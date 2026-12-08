#!/usr/bin/env python3
"""Checks that the host-published ports of the compose stack answer HTTP from this machine (any status code counts as reachable;
a reset, refusal or timeout counts as a failure). Exit 0 only if every port answers.
Usage: python scripts/check_ports.py [--wait 90] [--host 127.0.0.1] [PORT ...]
Without --host, a base-URL variable (GATEWAY_URL, BFF_URL, ...) moves its port's check to that URL's host and port."""
import argparse
import http.client
import os
import sys
import time
import urllib.parse

DEFAULT = {8080: "api-gateway", 8086: "bff", 8087: "frontend", 8180: "keycloak", 9090: "prometheus", 16686: "jaeger", 3000: "grafana", 4566: "s3-emulator"}
URL_VARS = {8080: "GATEWAY_URL", 8086: "BFF_URL", 8087: "FRONTEND_URL", 8180: "KEYCLOAK_URL", 9090: "PROMETHEUS_URL",
            16686: "JAEGER_URL", 3000: "GRAFANA_URL", 4566: "S3_EMULATOR_URL"}


def target(port: int, host: str | None = None, environ=None) -> tuple[str, int]:
    """Where to probe for this published port: --host, else the port's URL variable, else 127.0.0.1."""
    url = (os.environ if environ is None else environ).get(URL_VARS.get(port, ""))
    if host or not url:
        return host or "127.0.0.1", port
    parts = urllib.parse.urlsplit(url)
    return parts.hostname, parts.port or (443 if parts.scheme == "https" else 80)


def probe(host: str, port: int, timeout: float = 5.0) -> str:
    try:
        c = http.client.HTTPConnection(host, port, timeout=timeout)
        c.request("GET", "/")
        s = c.getresponse().status
        c.close()
        return f"HTTP {s}"
    except Exception as e:  # noqa: BLE001
        return "FAIL " + type(e).__name__


def run(host, ports, wait) -> dict:
    end = time.time() + wait
    res = {p: probe(*target(p, host)) for p in ports}
    while any(v.startswith("FAIL") for v in res.values()) and time.time() < end:
        time.sleep(5)
        res.update({p: probe(*target(p, host)) for p, v in res.items() if v.startswith("FAIL")})
    return res


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("ports", nargs="*", type=int)
    ap.add_argument("--host", help="default: the URL variable of each port, else 127.0.0.1")
    ap.add_argument("--wait", type=float, default=0)
    a = ap.parse_args(argv)
    ports = a.ports or list(DEFAULT)
    res = run(a.host, ports, a.wait)
    for p in ports:
        print(f"{p:>6} {DEFAULT.get(p, ''):<14} {res[p]}")
    bad = [p for p, v in res.items() if v.startswith("FAIL")]
    print("PORTS PASS" if not bad else f"PORTS FAIL: {', '.join(map(str, bad))}")
    return 0 if not bad else 1


if __name__ == "__main__":
    sys.exit(main())
