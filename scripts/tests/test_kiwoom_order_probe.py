"""외부 네트워크 없이 모의 주문 관찰 도구의 전송·기록·중단 계약을 검증한다."""

import argparse
import contextlib
import importlib.util
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from urllib.error import HTTPError, URLError


SPEC = importlib.util.spec_from_file_location("probe", Path(__file__).parents[1] / "kiwoom-order-probe.py")
probe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(probe)


class Response(io.BytesIO):
    def __init__(self, payload, status=200):
        super().__init__(json.dumps(payload).encode())
        self.code = status


class Opener:
    def __init__(self, responses):
        self.responses = iter(responses)
        self.requests = []

    def open(self, request, timeout):
        self.requests.append(request)
        response = next(self.responses)
        if isinstance(response, Exception):
            raise response
        return response


class ProbeTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.output = Path(self.temp.name) / "observations.jsonl"
        self.argv = ["--stock", "005930", "--price", "50000", "--conditions", "장중, 잔고 확인"]
        self.credentials = patch.dict(os.environ, {"KIWOOM_APP_KEY": "fixture-key",
                                                  "KIWOOM_SECRET_KEY": "fixture-secret"})
        self.credentials.start()
        self.addCleanup(self.credentials.stop)

    def run_probe(self, responses, cases, execute=True):
        opener = Opener(responses)
        args = self.argv + ["--output", str(self.output)]
        for case in cases:
            args += ["--case", case]
        if execute:
            args.append("--execute")
        with patch.object(probe, "build_opener", return_value=opener), \
                patch.object(probe.time, "sleep") as sleep, \
                contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            result = probe.main(args)
        return result, opener.requests, sleep

    def auth(self):
        return Response({"return_code": 0, "token": "fixture-token"})

    def records(self):
        return [json.loads(line) for line in self.output.read_text().splitlines()]

    def test_preview_has_no_network_or_output_file(self):
        result, requests, _ = self.run_probe([], ["qty-zero"], execute=False)
        self.assertEqual(result, 0)
        self.assertEqual(requests, [])
        self.assertFalse(self.output.exists())

    def test_http_error_is_recorded_and_next_case_runs_without_retry(self):
        error = HTTPError(probe.BASE_URL, 400, "bad request", {}, io.BytesIO(
            json.dumps({"return_code": 123, "return_msg": "관찰용 응답", "ord_no": ""}).encode()))
        result, requests, sleep = self.run_probe([
            self.auth(), error, Response({"return_code": "456", "return_msg": "다음 응답"})
        ], ["qty-zero", "price-missing"])
        self.assertEqual(result, 0)
        self.assertEqual(len(requests), 3)
        self.assertEqual(json.loads(requests[1].data)["ord_qty"], "0")
        self.assertNotIn("ord_uv", json.loads(requests[2].data))
        self.assertEqual(requests[1].get_header("Api-id"), "kt10000")
        self.assertEqual(requests[1].get_header("Authorization"), "Bearer fixture-token")
        self.assertTrue(all(req.full_url.startswith(probe.BASE_URL + "/") for req in requests))
        responses = self.records()[1::2]
        self.assertEqual([record["http_status"] for record in responses], [400, 200])
        self.assertEqual([record["return_code"] for record in responses], [123, "456"])
        self.assertEqual(responses[0]["conditions"], "장중, 잔고 확인")
        self.assertEqual(sleep.call_count, 2)
        self.assertTrue(all(call.args[0] >= 1 for call in sleep.call_args_list))
        self.assertEqual(self.output.stat().st_mode & 0o777, 0o600)

    def test_order_number_stops_even_on_error_code_and_zero_padding(self):
        for number in ["0000123", "0000000", 0]:
            with self.subTest(number=number):
                self.output.unlink(missing_ok=True)
                result, requests, _ = self.run_probe([
                    self.auth(), Response({"return_code": -1, "return_msg": "관찰", "ord_no": number})
                ], ["qty-zero", "qty-negative"])
                self.assertEqual(result, 2)
                self.assertEqual(len(requests), 2)
                self.assertEqual(self.records()[-1]["ord_no"], number)
                self.assertEqual(self.records()[-1]["stop_reason"], "order_number_returned")

    def test_uncertain_response_stops_without_retry(self):
        malformed = io.BytesIO(b"not json")
        malformed.code = 502
        for response in [URLError("fixture-token"), malformed,
                         Response([]), Response({"return_msg": "코드 없음"}),
                         Response({"return_code": 0, "return_msg": "번호 없음"})]:
            with self.subTest(response=type(response).__name__):
                self.output.unlink(missing_ok=True)
                result, requests, _ = self.run_probe([self.auth(), response], ["qty-zero", "qty-negative"])
                self.assertEqual(result, 2)
                self.assertEqual(len(requests), 2)
                self.assertIsNotNone(self.records()[-1]["stop_reason"])

    def test_logs_exclude_auth_fields_and_redact_echoed_credentials(self):
        self.run_probe([self.auth(), Response({
            "return_code": 123, "return_msg": "fixture-key fixture-secret fixture-token",
            "token": "must-not-log", "authorization": "must-not-log",
        })], ["qty-zero"])
        log = self.output.read_text()
        for value in ["fixture-key", "fixture-secret", "fixture-token", "authorization", "must-not-log"]:
            self.assertNotIn(value, log)
        self.assertIn("[REDACTED]", log)

    def test_record_failure_prevents_order_send(self):
        with patch.object(probe, "write_record", side_effect=OSError("disk full")):
            result, requests, _ = self.run_probe([self.auth()], ["qty-zero"])
        self.assertEqual(result, 1)
        self.assertEqual(len(requests), 1)

    def test_auth_failure_never_sends_order_or_logs_auth_payload(self):
        result, requests, _ = self.run_probe([Response({"return_code": 123, "token": "do-not-log"})], ["qty-zero"])
        self.assertEqual(result, 1)
        self.assertEqual(len(requests), 1)
        self.assertEqual(self.output.read_text(), "")

    def test_existing_output_prevents_all_network_requests(self):
        self.output.write_text("preserve")
        result, requests, _ = self.run_probe([], ["qty-zero"])
        self.assertEqual(result, 1)
        self.assertEqual(requests, [])
        self.assertEqual(self.output.read_text(), "preserve")

    def test_all_case_payloads_and_sell_api(self):
        parser = argparse.ArgumentParser()
        args = argparse.Namespace(
            case=list(probe.CASES), stock="005930", price="50000",
            invalid_stock="INVALID", excess_qty="10000", unheld_stock="000660")
        cases = {case["case"]: case for case in probe.build_cases(args, parser)}
        self.assertEqual(cases["qty-negative"]["request"]["ord_qty"], "-1")
        self.assertEqual(cases["qty-fractional"]["request"]["ord_qty"], "0.5")
        self.assertEqual(cases["insufficient-funds"]["request"]["ord_qty"], "10000")
        self.assertEqual(cases["unheld-sell"]["request"]["stk_cd"], "000660")
        for name in ["unheld-sell", "normal-sell"]:
            self.assertEqual(cases[name]["api_id"], "kt10001")
        self.assertEqual(cases["outside-hours"]["request"], cases["normal-buy"]["request"])

    def test_normal_case_and_duplicates_are_rejected_before_network(self):
        for cases in [["normal-buy", "qty-zero"], ["qty-zero", "qty-zero"]]:
            with self.subTest(cases=cases), self.assertRaises(SystemExit) as error:
                self.run_probe([], cases)
            self.assertEqual(error.exception.code, 2)

    def test_redirect_handler_refuses_followup_request(self):
        self.assertIsNone(probe.NoRedirect().redirect_request(None, None, 307, "", {}, "https://other.test"))


if __name__ == "__main__":
    unittest.main()
