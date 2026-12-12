#!/usr/bin/env python3
"""Characterize friendship races over real HTTP. Run ONLY with a fresh local QA DB."""
import argparse
import concurrent.futures
import json
import secrets
import threading
import urllib.error
import urllib.parse
import urllib.request

p = argparse.ArgumentParser(description=__doc__)
p.add_argument("--api", required=True)
p.add_argument("--runs", type=int, default=5, choices=range(1, 21))
p.add_argument("--disposable-db", action="store_true", required=True)
args = p.parse_args()
base = args.api.rstrip("/")
url = urllib.parse.urlsplit(base)
if (url.scheme, url.hostname, url.path) != ("http", "127.0.0.1", "/api/v1") or url.username or url.password or url.query or url.fragment:
    p.error("Only http://127.0.0.1:<port>/api/v1 is allowed")
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())

def req(method, path, data=None, actor=None):
    headers = {"Accept": "application/json"}
    if data is not None:
        headers["Content-Type"] = "application/json"
    if actor:
        headers["Authorization"] = "Bearer " + actor["token"]
    r = urllib.request.Request(base + path, method=method, data=None if data is None else json.dumps(data).encode(), headers=headers)
    try:
        response = opener.open(r, timeout=20)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        raw = response.read()
        return response.code, json.loads(raw) if raw else None

def require(result, status, label):
    actual, payload = result
    if actual != status:
        raise RuntimeError(f"{label}: expected HTTP {status}, got {actual}")
    return payload

def account():
    label = secrets.token_hex(5)
    email = f"qa-{label}@example.test"
    password = "Qa!9-" + secrets.token_urlsafe(16)
    require(req("POST", "/athletes/register", {"nombre": "QA " + label, "email": email, "password": password, "genero": "MASCULINO"}), 201, "register")
    login = require(req("POST", "/athletes/login", {"email": email, "password": password}), 200, "login")
    actor = {"id": login["atletaUuid"], "token": login["accessToken"]}
    require(req("POST", "/player-profiles", {"alias": "qa-" + label}, actor), 201, "profile")
    return actor

def send(a, b):
    return req("POST", "/social/friendships/requests", {"requesterUuid": a["id"], "targetUuid": b["id"]}, a)

def decision(b, fid, accept):
    return req("PUT", f"/social/friendships/requests/{fid}/decision", {"accept": accept}, b)

def run_pair(tasks):
    ready = threading.Barrier(2, timeout=15)
    def go(task):
        ready.wait()
        return task()
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
        results = [pool.submit(go, task) for task in tasks]
        return [f.result() for f in results]

def describe(results):
    return [{"http": http, "detail": (body or {}).get("errorCode") or (body or {}).get("status")} for http, body in results]

def records(kind, actor):
    return require(req("GET", f"/social/{kind}/{actor['id']}", actor=actor), 200, kind)

def audit():
    data = {"opposite_sends": [], "opposite_decisions": []}
    for _ in range(args.runs):
        a, b = account(), account()
        result = run_pair([lambda: send(a, b), lambda: send(b, a)])
        ss = records("friendships", a)
        notifications = records("notifications", a) + records("notifications", b)
        data["opposite_sends"].append({"outcomes": describe(result),
            "friendships": len(ss), "request_alerts": sum(n["type"] == "SOLICITUD_AMISTAD" for n in notifications)})
        a, b = account(), account()
        item = require(send(a, b), 201, "initial request")
        result = run_pair([lambda: decision(b, item["id"], True), lambda: decision(b, item["id"], False)])
        ss = records("friendships", a)
        notifications = records("notifications", a)
        data["opposite_decisions"].append({"outcomes": describe(result), "final": ss[0]["status"],
            "response_alerts": sum(n["type"] == "RESPUESTA_AMISTAD" for n in notifications)})
    return data

if __name__ == "__main__":
    print(json.dumps(audit(), indent=2))
