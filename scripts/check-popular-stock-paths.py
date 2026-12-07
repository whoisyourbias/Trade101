#!/usr/bin/env python3
"""Run loopback-only #54 checks against Vite, Spring and a controlled HTTPS Kiwoom fixture."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import shutil
import signal
import ssl
import subprocess
import tempfile
import threading
import time
from urllib.error import HTTPError
from urllib.request import ProxyHandler, build_opener


ROOT = Path(__file__).resolve().parents[1]
PATH = "/api/stocks/popular"
FIXTURE_KEY, FIXTURE_SECRET, FIXTURE_TOKEN = ("popular-fixture-key", "popular-fixture-secret", "popular-fixture-token")
RANKING = {"return_code": 0, "item_inq_rank": [
    {"stk_cd": "005930", "stk_nm": "검증 종목", "bigd_rank": "1", "past_curr_prc": "100"}
]}
QUOTES = {"return_code": 0, "atn_stk_infr": [
    {"stk_cd": "005930", "cur_prc": "101", "pred_pre": "1", "flu_rt": "1.00"}
]}


class JsonHandler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def reply(self, status, payload, continuation=None, body_delay=0):
        raw = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        if continuation:
            self.send_header("cont-yn", "Y")
            self.send_header("next-key", continuation)
        self.end_headers()
        if body_delay:
            time.sleep(body_delay)
        self.wfile.write(raw)


def provider_handler(state, disconnected):
    class Provider(JsonHandler):
        def do_POST(self):
            self.rfile.read(int(self.headers["Content-Length"]))
            api_id = "au10001" if self.path == "/oauth2/token" else self.headers.get("api-id")
            with state["lock"]:
                state[api_id] = state.get(api_id, 0) + 1
                number = state[api_id]
            if api_id == "au10001":
                if number == 1:
                    self.reply(503, {"return_code": 9000, "return_msg": FIXTURE_SECRET})
                else:
                    self.reply(200, {"return_code": 0, "token_type": "bearer",
                                     "token": FIXTURE_TOKEN, "expires_dt": "20991231150000"})
            elif api_id == "ka00198":
                if number in (2, 3):
                    time.sleep(4.1)
                    self.reply(200, {"return_code": 0, "item_inq_rank": []}, str(number), .28)
                else:
                    if number == 4:
                        time.sleep(1.2)
                    self.reply(200, RANKING)
            elif api_id == "ka10095":
                if number == 1:
                    self.reply(200, QUOTES)
                else:
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.send_header("Transfer-Encoding", "chunked")
                    self.end_headers()
                    try:
                        for _ in range(50):
                            self.wfile.write(b"1\r\n \r\n")
                            self.wfile.flush()
                            time.sleep(.2)
                    except OSError:
                        disconnected.set()
            else:
                self.reply(404, {})
    return Provider


def fetch(port, timeout=2):
    start = time.monotonic()
    try:
        opener = build_opener(ProxyHandler({}))
        try:
            response = opener.open(f"http://127.0.0.1:{port}{PATH}", timeout=timeout)
        except HTTPError as error:
            response = error
        with response:
            return {"status": response.status, "requestId": response.headers.get("X-Request-Id"),
                    "ms": round((time.monotonic() - start) * 1000, 2), "body": json.load(response)}
    except OSError as error:
        return {"status": None, "ms": round((time.monotonic() - start) * 1000, 2),
                "error": type(error).__name__}


def relay_handler(backend_port, browser_fixture):
    class Relay(JsonHandler):
        def do_GET(self):
            if self.path != PATH:
                self.reply(404, {})
                return
            if browser_fixture["mode"] == "timeout":
                time.sleep(6)
            result = browser_fixture["error"] if browser_fixture["mode"] == "error" else fetch(backend_port, 7)
            try:
                self.reply(result["status"] or 504, result.get("body", {}))
            except (BrokenPipeError, ConnectionResetError):
                pass
    return Relay


@contextmanager
def serving(handler, tls=None, port=0):
    server = ThreadingHTTPServer(("127.0.0.1", port), handler)
    if tls:
        server.socket = tls.wrap_socket(server.socket, server_side=True)
    worker = threading.Thread(target=server.serve_forever, daemon=True)
    worker.start()
    try:
        yield server.server_port
    finally:
        server.shutdown()
        server.server_close()
        worker.join()


@contextmanager
def launch(command, cwd, report, name, env):
    with (report / name).open("wb") as log:
        process = subprocess.Popen(command, cwd=cwd, env=env, stdout=log, stderr=subprocess.STDOUT,
                                   start_new_session=True)
    try:
        yield process
    finally:
        if process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait()


def await_result(predicate, seconds, label):
    stop = time.monotonic() + seconds
    while time.monotonic() < stop:
        result = predicate()
        if result:
            return result
        time.sleep(.2)
    raise AssertionError(f"Timed out waiting for {label}")


def paused_pair(pid, backend, front):
    os.kill(pid, signal.SIGSTOP)
    try:
        with ThreadPoolExecutor(max_workers=2) as pool:
            proxied, direct = pool.submit(fetch, front), pool.submit(fetch, backend)
            return {"proxy": proxied.result(), "direct": direct.result()}
    finally:
        os.kill(pid, signal.SIGCONT)


def assert_no_credentials(*values):
    output = json.dumps(values, ensure_ascii=False)
    assert not any(secret in output for secret in (FIXTURE_KEY, FIXTURE_SECRET, FIXTURE_TOKEN))


def browser_check(port, fixture, report):
    session = f"trade101-{os.getpid()}"

    def run(*args):
        return subprocess.run(["agent-browser", "--session", session, *args],
                              check=True, text=True, capture_output=True, timeout=30).stdout

    records = {}
    try:
        run("open", f"http://127.0.0.1:{port}/")
        for mode, expected in (("normal", "검증 종목"), ("error", "순위를 불러오지 못했습니다"),
                               ("timeout", "순위를 불러오지 못했습니다")):
            fixture["mode"] = mode
            run("network", "requests", "--clear")
            run("reload")
            run("wait", "--text", expected)
            dom = run("get", "html", "main")
            network = run("network", "requests", "--filter", PATH)
            request_ids = run("network", "requests", "--filter", PATH, "--json")
            assert_no_credentials(dom, network, request_ids)
            expected_status = {"normal": "200", "error": "503"}.get(mode)
            if expected_status:
                assert expected_status in network, network
                body = run("eval", f"fetch({json.dumps(PATH)}).then(response => response.text())")
                assert_no_credentials(body)
            else:
                assert "200" not in network and "503" not in network, network
            records[mode] = {"dom": dom, "network": network}
        fixture["mode"] = "normal"
        run("find", "role", "button", "click", "--name", "다시 시도")
        run("wait", "--text", "검증 종목")
        records["retry"] = {"dom": run("get", "html", "main")}
        assert_no_credentials(records)
        (report / "browser.json").write_text(json.dumps(records, ensure_ascii=False, indent=2))
    finally:
        fixture["mode"] = "normal"
        run("close")


def configure_tls(report, keytool):
    config = report / "openssl.cnf"
    config.write_text("[req]\ndistinguished_name=dn\nprompt=no\nx509_extensions=ext\n"
                      "[dn]\nCN=localhost\n[ext]\nsubjectAltName=DNS:localhost,IP:127.0.0.1\n")
    key, cert, store = (report / name for name in ("key.pem", "cert.pem", "trust.p12"))
    subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                    "-config", str(config), "-keyout", str(key), "-out", str(cert)], check=True, capture_output=True)
    subprocess.run([keytool, "-importcert", "-noprompt", "-alias", "fixture", "-file", str(cert),
                    "-keystore", str(store), "-storetype", "PKCS12", "-storepass", "changeit"],
                   check=True, capture_output=True)
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(cert, key)
    return tls, store


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--backend-port", type=int, default=18056)
    parser.add_argument("--frontend-port", type=int, default=15173)
    parser.add_argument("--browser", action="store_true", help="run an isolated Chromium session using agent-browser")
    args = parser.parse_args()
    for command in ["node", "keytool", "openssl"] + (["agent-browser"] if args.browser else []):
        if not shutil.which(command):
            parser.error(f"{command} is required on PATH")
    report = Path(tempfile.mkdtemp(prefix="trade101-popular-check-"))
    print(f"evidence={report}", flush=True)
    java_bin = Path(os.environ["JAVA_HOME"]) / "bin" if "JAVA_HOME" in os.environ else None
    java = str(java_bin / "java") if java_bin else "java"
    keytool = str(java_bin / "keytool") if java_bin else "keytool"
    with (report / "build.log").open("wb") as log:
        subprocess.run(["./gradlew", "bootJar"], cwd=ROOT / "backend", check=True,
                       stdout=log, stderr=subprocess.STDOUT)
    jars = sorted((ROOT / "backend/build/libs").glob("*.jar"), key=lambda jar: jar.stat().st_mtime, reverse=True)
    boot_jar = next(jar for jar in jars if not jar.name.endswith("-plain.jar"))
    tls, store = configure_tls(report, keytool)
    state, disconnected = {"lock": threading.Lock()}, threading.Event()
    fixture = {"mode": "normal"}
    backend, front = args.backend_port, args.frontend_port
    exclusions = ["jdbc.autoconfigure.DataSourceAutoConfiguration",
                  "hibernate.autoconfigure.HibernateJpaAutoConfiguration",
                  "flyway.autoconfigure.FlywayAutoConfiguration"]
    with serving(provider_handler(state, disconnected), tls) as provider, serving(relay_handler(backend, fixture)) as relay:
        env = dict(os.environ, JDK_JAVA_OPTIONS=f'-Djavax.net.ssl.trustStore="{store}" -Djavax.net.ssl.trustStorePassword=changeit')
        spring = ["--spring.profiles.active=verification-fixture", "--server.address=127.0.0.1",
                  f"--server.port={backend}", f"--trade101.kiwoom.base-url=https://127.0.0.1:{provider}",
                  f"--trade101.kiwoom.app-key={FIXTURE_KEY}", f"--trade101.kiwoom.secret-key={FIXTURE_SECRET}",
                  "--logging.level.com.trade101.domain.stock=DEBUG",
                  "--logging.level.com.trade101.infra.kiwoom.client.KiwoomResponse=DEBUG",
                  "--spring.autoconfigure.exclude=" + ",".join(f"org.springframework.boot.{name}" for name in exclusions)]
        api = [java, "-jar", str(boot_jar), *spring]
        vite = ["node", "node_modules/vite/bin/vite.js", "--host", "127.0.0.1", "--port", str(front), "--strictPort"]
        direct_proxy = dict(os.environ, VITE_API_PROXY_TARGET=f"http://127.0.0.1:{backend}")
        with launch(api, ROOT / "backend", report, "backend.log", env) as application, \
                launch(vite, ROOT / "frontend", report, "frontend.log", direct_proxy) as proxy:
            def error_response():
                response = fetch(backend)
                code = (response.get("body", {}).get("error") or {}).get("code")
                return response if code == "POPULAR_RANKING_UNAVAILABLE" else None

            fixture["error"] = await_result(error_response, 45, "real backend 503")
            await_result(lambda: fetch(backend)["status"] == 200, 30, "normal ranking and quote")
            proxy_delay = paused_pair(proxy.pid, backend, front)
            assert application.poll() is None, "Fixture backend is no longer running"
            backend_delay = paused_pair(application.pid, backend, front)
            assert proxy_delay["proxy"]["status"] is None and proxy_delay["direct"]["status"] == 200
            assert all(result["status"] is None for result in backend_delay.values())

            provider_pairs = []
            with ThreadPoolExecutor(max_workers=2) as pool:
                stop = time.monotonic() + 36
                while not disconnected.is_set() and time.monotonic() < stop:
                    proxied, direct = pool.submit(fetch, front), pool.submit(fetch, backend)
                    provider_pairs.append({"proxy": proxied.result(), "direct": direct.result()})
                    disconnected.wait(1)
            assert disconnected.is_set(), "The supplier did not observe cancellation"
            assert all(result["status"] == 200 and result["requestId"]
                       for pair in provider_pairs for result in pair.values())
            log = (report / "backend.log").read_text()
            assert all(marker in log for marker in ("stage=rate_wait status=none", "stage=headers status=200",
                                                    "stage=body_timeout status=200", "collectionId=", "requestId="))
            paths = {"proxy_paused": proxy_delay, "backend_paused": backend_delay, "provider_delay": provider_pairs}
            assert_no_credentials(paths, fixture["error"], log, (report / "frontend.log").read_text())
            (report / "paths.json").write_text(json.dumps(paths, ensure_ascii=False, indent=2))
            if args.browser:
                proxy.terminate()
                proxy.wait(timeout=5)
                with launch(vite, ROOT / "frontend", report, "browser-vite.log",
                            dict(os.environ, VITE_API_PROXY_TARGET=f"http://127.0.0.1:{relay}")):
                    await_result(lambda: fetch(front)["status"] == 200, 10, "browser Vite proxy")
                    browser_check(front, fixture, report)
                    assert_no_credentials((report / "backend.log").read_text(), (report / "browser-vite.log").read_text())
    print(f"PASS: path comparisons={len(provider_pairs)}; browser={args.browser}")


if __name__ == "__main__":
    main()
