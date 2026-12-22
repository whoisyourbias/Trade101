"""외부 네트워크 없이 GMS 관찰 도구의 미리보기·요청 본문·비밀값 보호를 검증한다."""

import contextlib
import importlib.util
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from urllib.error import HTTPError


SPEC = importlib.util.spec_from_file_location("gms_probe", Path(__file__).parents[1] / "gms-responses-probe.py")
probe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(probe)

SECRET = "test-key-abc"
ENV = {"GMS_API_KEY": SECRET, "GMS_BASE_URL": "https://gms.example/v1", "GMS_MODEL": "m"}


class Response(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class Opener:
    def __init__(self, outcomes):
        self.outcomes = iter(outcomes)
        self.requests = []

    def open(self, request, timeout):
        self.requests.append(request)
        outcome = next(self.outcomes)
        if isinstance(outcome, Exception):
            raise outcome
        return Response(json.dumps(outcome).encode())


def message(text):
    return {"status": "completed", "output": [{"type": "message", "content": [{"type": "output_text", "text": text}]}]}


def run(argv, opener=None):
    out = io.StringIO()
    err = io.StringIO()
    with patch.dict(os.environ, ENV, clear=True), contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
        code = probe.main(argv, opener=opener)
    return code, [json.loads(line) for line in out.getvalue().splitlines()], err.getvalue()


class GmsResponsesProbeTest(unittest.TestCase):
    def test_preview_sends_nothing_and_shows_all_cases(self):
        opener = Opener([])
        code, lines, _ = run([], opener)
        self.assertEqual(code, 0)
        self.assertEqual([line["case"] for line in lines], list(probe.CASES))
        self.assertEqual(opener.requests, [])

    def test_bodies_differ_only_by_case_fields(self):
        basic = probe.build_body("basic", "m")
        instructions = probe.build_body("instructions", "m")
        schema = probe.build_body("json-schema", "m")
        self.assertEqual(set(basic), {"model", "input", "store"})
        self.assertFalse(basic["store"])
        self.assertIn("instructions", instructions)
        self.assertEqual(schema["text"]["format"]["type"], "json_schema")
        self.assertTrue(schema["text"]["format"]["strict"])

    def test_execute_posts_to_responses_and_parses_json_output(self):
        opener = Opener([message('{"summary": "s", "advice": null}')])
        code, lines, _ = run(["--execute", "--case", "json-schema"], opener)
        self.assertEqual(code, 0)
        self.assertEqual(opener.requests[0].full_url, "https://gms.example/v1/responses")
        self.assertTrue(lines[0]["json_parsed"])
        self.assertEqual(lines[0]["json_keys"], ["advice", "summary"])

    def test_http_error_reports_error_fields_without_secret(self):
        body = json.dumps({"error": {"type": "invalid_request_error", "param": "text", "message": "bad " + SECRET}})
        error = HTTPError("https://gms.example/v1/responses", 400, "Bad", {}, io.BytesIO(body.encode()))
        code, lines, _ = run(["--execute", "--case", "basic"], Opener([error]))
        self.assertEqual(code, 0)
        self.assertEqual(lines[0]["http_status"], 400)
        self.assertEqual(lines[0]["error"]["param"], "text")
        self.assertNotIn(SECRET, json.dumps(lines))

    def test_non_https_base_url_is_refused(self):
        with tempfile.NamedTemporaryFile("w", suffix=".env", delete=False) as env_file:
            env_file.write("GMS_API_KEY=k\nGMS_BASE_URL=http://gms.example/v1\n")
        try:
            code, _, err = run(["--env-file", env_file.name])
        finally:
            os.unlink(env_file.name)
        self.assertEqual(code, 1)
        self.assertIn("https", err)

    def test_execute_without_key_sends_nothing(self):
        opener = Opener([])
        with patch.dict(os.environ, {"GMS_BASE_URL": "https://gms.example/v1"}, clear=True):
            with contextlib.redirect_stderr(io.StringIO()):
                code = probe.main(["--execute"], opener=opener)
        self.assertEqual(code, 1)
        self.assertEqual(opener.requests, [])


if __name__ == "__main__":
    unittest.main()
