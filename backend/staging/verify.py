"""Focused acceptance for an authorized, empty Day 7 disposable Compose deployment."""
import argparse
import contextlib
import hashlib
import http.client
import json
import os
import re
import secrets
import socket
import ssl
import subprocess
import time
from pathlib import Path
from types import SimpleNamespace
from urllib.parse import urlsplit
from uuid import UUID, uuid4

import bcrypt
import websocket


HERE = Path(__file__).resolve().parent
DB = "nexa_day7_android_disposable"
CONTACTS = "/api/v1/contacts"
DIRECT = "/api/v1/conversations"


def require(condition, checkpoint):
    if not condition:
        raise RuntimeError(checkpoint)


class Probe:
    def __init__(self, args):
        self.origin = urlsplit(args.origin)
        require(self.origin.scheme == "https" and self.origin.hostname and not self.origin.username
                and not self.origin.password and self.origin.path in ("", "/")
                and not self.origin.query and not self.origin.fragment, "Expected an HTTPS origin")
        self.address = args.connect or self.origin.hostname
        self.context = ssl.create_default_context(cafile=args.ca)
        self.compose = ["docker", "compose", "-p", args.project, "-f", str(HERE / "compose.yaml")]

    def tls(self):
        raw = socket.create_connection((self.address, self.origin.port or 443), timeout=8)
        return self.context.wrap_socket(raw, server_hostname=self.origin.hostname)

    def request(self, method, path, status, token=None, body=None, headers=None):
        with contextlib.closing(http.client.HTTPSConnection(self.origin.hostname, self.origin.port or 443)) as conn:
            conn.sock = self.tls()
            request_headers = {"Accept": "application/json", **(headers or {})}
            if token:
                request_headers["Authorization"] = "Bearer " + token
            if body is not None:
                request_headers["Content-Type"] = "application/json"
            conn.request(method, path, None if body is None else json.dumps(body), request_headers)
            response = conn.getresponse()
            data = response.read()
            require(response.status == status, f"{method} {path}: expected {status}, received {response.status}")
            if status in (401, 503):
                require("no-store" in (response.getheader("Cache-Control") or ""), "Sensitive response cache control")
            if "application/json" in (response.getheader("Content-Type") or ""):
                return json.loads(data)
            return data

    def sql(self, script, variables=(), fixture_hashes=None):
        command = ["psql", "-X", "-Atq", "-v", "ON_ERROR_STOP=1", "-U", "nexa_staging", "-d", DB]
        for value in variables:
            command += ["-v", value]
        data = script.read_text(encoding="utf-8")
        if fixture_hashes:
            # Transfer hashes through stdin so they are absent from subprocess arguments and logs.
            command = ["sh", "-ec", """
                read -r NEXA_DAY7_HASH_A; read -r NEXA_DAY7_HASH_B; read -r NEXA_DAY7_HASH_C
                export NEXA_DAY7_HASH_A NEXA_DAY7_HASH_B NEXA_DAY7_HASH_C
                exec "$@"
            """, "sh", *command]
            data = "\n".join(fixture_hashes) + "\n" + data
        result = subprocess.run(self.compose + ["exec", "-T", "db", *command],
                                input=data.encode(), capture_output=True, timeout=20)
        require(result.returncode == 0, "Disposable PostgreSQL fixture or correlation failed")
        return result.stdout.decode().splitlines()

    def connect(self, token):
        endpoint = "wss://" + self.origin.netloc + "/realtime"
        tls_socket = self.tls()
        try:
            headers = {"Authorization": "Bearer " + token} if token else {}
            return websocket.create_connection(endpoint, socket=tls_socket, timeout=8,
                                               suppress_origin=True, header=headers)
        except Exception:
            tls_socket.close()
            raise

    def reject_upgrade(self, token, status):
        try:
            ws = self.connect(token)
        except websocket.WebSocketBadStatusException as exc:
            require(exc.status_code == status, f"WSS upgrade: expected {status}, received {exc.status_code}")
            return
        ws.close(timeout=1)
        raise RuntimeError(f"Unexpected WSS upgrade, expected HTTP {status}")

    def restart(self, service):
        subprocess.run(self.compose + ["restart", service], check=True, capture_output=True, timeout=30)

    def recover(self, path, token):
        for _ in range(45):
            try:
                return self.request("GET", path, 200, token)
            except (OSError, RuntimeError, http.client.HTTPException):
                time.sleep(1)
        raise RuntimeError("Staging failed to recover")

    def quick_tunnel(self):
        url_pattern = r"https://[a-z0-9-]+\.trycloudflare\.com"

        def check_route(previous=None):
            deadline = time.monotonic() + 80
            last_failure = "connector has not advertised a new URL"
            while time.monotonic() < deadline:
                logs = subprocess.run(self.compose + ["logs", "--no-color", "--tail", "100", "quick-tunnel"],
                                      capture_output=True, text=True, check=True, timeout=10)
                urls = re.findall(url_pattern, logs.stdout)
                if urls and urls[-1] != previous:
                    origin = urls[-1]
                    edge = Probe(SimpleNamespace(origin=origin, connect=None, ca=None, project="unused"))
                    try:
                        require(edge.request("GET", "/healthz", 200) == b"NEXA Day 7 smoke", "Edge health")
                        edge.reject_upgrade(None, 401)
                        edge.request("GET", "/api/v1/users/me", 404)
                        with edge.tls() as tls:
                            cert = tls.getpeercert()
                            chain = [hashlib.sha256(entry).hexdigest() for entry in tls.get_verified_chain()]
                    except (OSError, RuntimeError, http.client.HTTPException, websocket.WebSocketException) as exc:
                        last_failure = f"{type(exc).__name__}: {exc}" if isinstance(exc, (OSError, RuntimeError)) else type(exc).__name__
                        time.sleep(1)
                        continue
                    print("Temporary Cloudflare HTTPS origin", origin)
                    print("Cloudflare TLS", json.dumps({"issuer": cert["issuer"], "san": cert["subjectAltName"],
                                                        "expires": cert["notAfter"], "chainSha256": chain}))
                    return origin
                time.sleep(1)
            raise RuntimeError(f"Quick Tunnel HTTPS/WSS probe timed out: {last_failure}")

        try:
            subprocess.run(self.compose + ["up", "-d", "quick-tunnel"],
                           capture_output=True, check=True, timeout=30)
            initial = check_route()
            self.restart("quick-tunnel")
            check_route(previous=initial)
            print("PASS temporary Cloudflare HTTPS, anonymous WSS 401, API isolation and connector restart")
        finally:
            subprocess.run(self.compose + ["stop", "quick-tunnel"], capture_output=True, check=True, timeout=30)

    @staticmethod
    def frame(ws, kind):
        message = json.loads(ws.recv())
        require(message.get("type") == kind, "Unexpected WSS event type")
        return message

    def run(self):
        self.request("GET", "/api/v1/users/me", 401)
        self.request("GET", "/.well-known/jwks.json", 200)
        print("PASS trusted HTTPS health, JWT rejection, same-origin JWKS")
        fixture = HERE.parent / "scripts/day7-android-fixtures.sql"
        passwords = [secrets.token_urlsafe(24) for _ in range(3)]
        hashes = ["{bcrypt}" + bcrypt.hashpw(value.encode(), bcrypt.gensalt(rounds=10)).decode()
                  for value in passwords]
        self.sql(fixture, fixture_hashes=hashes)
        phones = [f"+1202555015{index}" for index in (1, 2, 3)]
        accounts = [self.request("POST", "/api/v1/auth/login", 200,
                                 body={"phoneE164": phone, "password": password})
                    for phone, password in zip(phones, passwords)]
        a, b, c = [login["accessToken"] for login in accounts]
        ids = [self.request("GET", "/api/v1/users/me", 200, token)["id"] for token in (a, b, c)]
        require(len(set(ids)) == 3 and len({login["sessionId"] for login in accounts}) == 3,
                "Independent accounts and sessions")
        found = self.request("POST", CONTACTS + "/search", 200, a, {"phoneE164": phones[1]})
        require(found["person"]["id"] == ids[1], "Contacts discovery")
        request_id = str(uuid4())
        self.request("POST", CONTACTS + "/friend-requests", 200, a,
                     {"recipientId": ids[1], "operationId": request_id})
        self.request("POST", CONTACTS + f"/friend-requests/{request_id}/accept", 200, b)
        print("PASS A/B/C independent JWT sessions and Contacts friendship")

        left = self.request("POST", DIRECT + "/direct", 201, a, {"peerUserId": ids[1]})
        right = self.request("POST", DIRECT + "/direct", 200, b, {"peerUserId": ids[0]})
        conversation = left["id"]
        require(right["id"] == conversation, "Canonical DIRECT")
        UUID(conversation)
        self.sql(fixture, ("history=1",))
        messages = f"{DIRECT}/{conversation}/messages"
        self.request("GET", messages, 404, c)
        with contextlib.ExitStack() as stack:
            def peer(token, user, subscribe=True):
                ws = self.connect(token)
                stack.callback(ws.close, timeout=1)
                ready = self.frame(ws, "connection.ready")
                require(ready["authenticatedUserId"] == user, "READY actor")
                UUID(ready["connectionGeneration"])
                if subscribe:
                    self.request("POST", "/realtime/subscriptions", 201, token,
                                 {"conversationId": conversation},
                                 {"X-Realtime-Connection": ready["connectionGeneration"]})
                return ws, ready["connectionGeneration"]

            ws_a, generation_a = peer(a, ids[0])
            ws_b, generation_b = peer(b, ids[1])
            _, generation_c = peer(c, ids[2], subscribe=False)
            self.request("POST", "/realtime/subscriptions", 404, c, {"conversationId": conversation},
                         {"X-Realtime-Connection": generation_c})
            require(len({generation_a, generation_b, generation_c}) == 3, "Unique WSS UUID generations")

            def transmit(ws, binding):
                operation = {"type": "message.send", "schemaVersion": 1, "conversationId": conversation,
                             "payload": {"directAuthorityId": binding, "clientMessageId": str(uuid4()),
                                         "body": "Day 7 disposable staging probe"}}
                ws.send(json.dumps(operation))
                ack = self.frame(ws, "message.ack")["payload"]
                require(ack["persisted"] and ack["clientMessageId"] == operation["payload"]["clientMessageId"],
                        "ACK correlation")
                rows = self.sql(HERE / "verify-correlation.sql", (f"conversation_id={conversation}",))
                require(any(ack["messageId"] in row and ack["clientMessageId"] in row for row in rows),
                        "PostgreSQL commit visible when ACK arrives")
                return operation, ack

            operation, first = transmit(ws_a, left["directAuthorityId"])
            require(self.frame(ws_b, "message.live")["payload"]["messageId"] == first["messageId"], "B LIVE")
            ws_a.send(json.dumps(operation))
            require(self.frame(ws_a, "message.ack")["payload"] == first, "Frozen replay ACK")
            require(len(self.request("GET", messages, 200, b)["items"]) == 1, "Replay row/sequence isolation")
            replacement, generation = peer(b, ids[1])
            require(generation != generation_b, "Reconnect must replace UUID generation")
            self.request("POST", "/realtime/subscriptions", 404, b, {"conversationId": conversation},
                         {"X-Realtime-Connection": generation_b})
            _, second = transmit(replacement, right["directAuthorityId"])
            require(self.frame(ws_a, "message.live")["payload"]["messageId"] == second["messageId"], "A reply LIVE")
            require((first["serverSequence"], second["serverSequence"]) == ("1", "2"), "Exact sequences")
            self.request("POST", "/api/v1/auth/logout", 204, body={"refreshToken": accounts[1]["refreshToken"]})
            self.request("GET", messages, 401, b)
            self.reject_upgrade(b, 401)
        print("PASS common-origin WSS READY, ACK-after-commit, bidirectional LIVE, replay, reconnect, logout and C denial")

        self.restart("db")
        self.restart("app")
        self.restart("proxy")
        history = self.recover(messages, a)["items"]
        message_ids = [first["messageId"], second["messageId"]]
        require([message["messageId"] for message in history] == message_ids,
                "REST recovery must match committed PostgreSQL history")
        with contextlib.closing(self.connect(a)) as ws:
            require(self.frame(ws, "connection.ready")["authenticatedUserId"] == ids[0], "READY after restart")
        rows = self.sql(HERE / "verify-correlation.sql", (f"conversation_id={conversation}",))
        require(len(rows) == 3 and rows[-1] == "2|2", "Expected two persisted rows with distinct sequences")
        for row in rows[:-1]:
            print("PostgreSQL correlation", row)
        print("PASS PostgreSQL, backend and Caddy restart, fresh READY and persisted sequence 1/2")
        return a


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("origin")
    parser.add_argument("--project", required=True)
    parser.add_argument("--ca", help="Approved CA PEM. Default uses the platform trust store.")
    parser.add_argument("--connect", help="Local loopback address override with unchanged TLS hostname.")
    parser.add_argument("--check-wss-off", action="store_true", help="Recreate the local disposable app with WSS off.")
    parser.add_argument("--quick-tunnel", action="store_true", help="Run and close an explicitly authorized public smoke.")
    args = parser.parse_args()
    require(args.project.startswith("nexa-day7-"), "Expected a dedicated Day 7 Compose project")
    if args.connect:
        require(args.connect in ("127.0.0.1", "::1") and args.ca, "Address override is for trusted loopback only")
    require(not args.check_wss_off or (args.ca and args.project.startswith("nexa-day7-local-")),
            "The disabled WSS check requires the local disposable Compose project")
    require(not args.quick_tunnel or (args.connect and args.project.startswith("nexa-day7-local-")),
            "Public tunnel smoke requires the dedicated loopback-runner project")
    probe = Probe(args)
    if args.quick_tunnel:
        probe.quick_tunnel()
    token = probe.run()
    if args.check_wss_off:
        subprocess.run(probe.compose + ["up", "-d", "--no-deps", "--wait", "--wait-timeout", "130", "app"],
                       check=True, capture_output=True, timeout=145,
                       env={**os.environ, "NEXA_STAGE_WSS_ENABLED": "false"})
        probe.reject_upgrade(token, 404)
        print("PASS authenticated WSS disabled over HTTPS returns concealed HTTP 404")


if __name__ == "__main__":
    main()
