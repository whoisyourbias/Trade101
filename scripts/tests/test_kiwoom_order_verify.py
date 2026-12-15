"""로컬 보조 스크립트를 정리한 실행기의 조회·계산·전송 조건을 검증한다."""

import contextlib
import importlib.util
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from test_kiwoom_order_probe import Opener, Response


SPEC = importlib.util.spec_from_file_location("verify", Path(__file__).parents[1] / "kiwoom-order-verify.py")
verify = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(verify)


def response(payload, continuation=None):
    result = Response(payload)
    result.headers = {"cont-yn": continuation} if continuation else {}
    return result


def auth():
    return response({"return_code": 0, "token": "verify-token"})


def stock():
    return response({"return_code": 0, "return_msg": "조회 완료", "stk_cd": "005930",
                     "stk_nm": "삼성전자", "cur_prc": "-169800",
                     "lst_pric": "-122900", "upl_pric": "+228000"})


def limits(**overrides):
    payload = {"return_code": 0, "return_msg": "조회 완료", "aplc_rt": "20%",
               "profa_rt": "40%", "profa_20ord_alowq": "000000000294",
               "profa_40ord_alowq": "000000000147", "min_ord_alowq": "000000000058"}
    payload.update(overrides)
    return response(payload)


class VerificationTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.env = self.root / ".env"
        self.env.write_text('export KIWOOM_APP_KEY="verify-key"\nKIWOOM_SECRET_KEY=verify-secret # 주석\n'
                            'KIWOOM_BASE_URL=https://mockapi.kiwoom.com\n')
        self.log = self.root / "observations.jsonl"
        self.marker = self.root / "attempted"

    def run_verify(self, responses, args):
        opener = Opener(responses)
        arguments = ["--env-file", str(self.env), "--output", str(self.log),
                     "--attempt-file", str(self.marker)] + args
        with patch.object(verify.probe, "build_opener", return_value=opener), \
                patch.object(verify.time, "sleep"), contextlib.redirect_stdout(io.StringIO()), \
                contextlib.redirect_stderr(io.StringIO()):
            result = verify.main(arguments)
        return result, opener.requests

    def records(self):
        return [json.loads(line) for line in self.log.read_text().splitlines()]

    def test_default_excess_only_queries_and_does_not_consume_attempt(self):
        result, requests = self.run_verify([auth(), stock(), limits()], ["--mode", "excess"])
        self.assertEqual(result, 0)
        self.assertEqual(len(requests), 3)
        self.assertFalse(self.marker.exists())
        calculation = next(r for r in self.records() if r["event"] == "calculation")
        self.assertEqual(calculation["available_qty"], 294)
        self.assertEqual(calculation["order_qty"], 588)
        self.assertEqual(calculation["order_amount"], 99842400)
        self.assertEqual(self.log.stat().st_mode & 0o777, 0o600)

    def test_excess_uses_applied_rate_and_sends_one_order(self):
        result, requests = self.run_verify([auth(), stock(), limits(), response({
            "return_code": 20, "return_msg": "증거금 부족"})], ["--mode", "excess", "--execute"])
        self.assertEqual(result, 0)
        self.assertEqual(len(requests), 4)
        self.assertEqual(requests[-1].get_header("Api-id"), "kt10000")
        self.assertEqual(json.loads(requests[-1].data), {
            "dmst_stex_tp": "KRX", "stk_cd": "005930", "ord_qty": "588", "ord_uv": "169800", "trde_tp": "0"})
        self.assertEqual(self.marker.read_text(), str(self.log.resolve()))
        self.assertEqual(self.marker.stat().st_mode & 0o777, 0o600)
        self.assertEqual(self.records()[-1]["return_code"], 20)

    def test_missing_invalid_or_too_large_limits_never_send_order(self):
        for override in [{"aplc_rt": ""}, {"profa_20ord_alowq": ""},
                         {"profa_20ord_alowq": "0"}, {"profa_20ord_alowq": "0.5"},
                         {"profa_20ord_alowq": "999999999999"}]:
            with self.subTest(override=override):
                self.log.unlink(missing_ok=True)
                result, requests = self.run_verify([auth(), stock(), limits(**override)],
                                                  ["--mode", "excess", "--execute"])
                self.assertEqual(result, 1)
                self.assertEqual(len(requests), 3)
                self.assertFalse(self.marker.exists())

    def test_existing_attempt_blocks_all_network(self):
        self.marker.write_text("previous")
        result, requests = self.run_verify([], ["--mode", "excess", "--execute"])
        self.assertEqual(result, 1)
        self.assertEqual(requests, [])
        self.assertFalse(self.log.exists())

    def test_existing_output_blocks_all_network(self):
        self.log.write_text("preserve")
        result, requests = self.run_verify([], ["--mode", "excess"])
        self.assertEqual(result, 1)
        self.assertEqual(requests, [])
        self.assertEqual(self.log.read_text(), "preserve")

    def test_order_number_stops_selected_cases(self):
        result, requests = self.run_verify([auth(), stock(), response({
            "return_code": 0, "return_msg": "접수", "ord_no": "0000123"})],
            ["--mode", "cases", "--case", "qty-zero", "--case", "qty-negative", "--execute"])
        self.assertEqual(result, 2)
        self.assertEqual(len(requests), 3)
        self.assertEqual(self.records()[-1]["stop_reason"], "order_number_returned")

    def test_unheld_sell_requires_complete_balance_and_no_holdings(self):
        for rows, continuation in [([], "Y"), ([{"stk_cd": "A005930", "rmnd_qty": "1"}], None),
                                   (None, None), ([{"stk_cd": "A005930", "rmnd_qty": ""}], None)]:
            with self.subTest(rows=rows, continuation=continuation):
                self.log.unlink(missing_ok=True)
                result, requests = self.run_verify([auth(), stock(), response({
                    "return_code": 0, "acnt_evlt_remn_indv_tot": rows}, continuation)],
                    ["--mode", "cases", "--case", "unheld-sell", "--execute"])
                self.assertEqual(result, 1)
                self.assertEqual(len(requests), 3)

    def test_unheld_sell_uses_sell_api_when_empty_last_page(self):
        result, requests = self.run_verify([auth(), stock(), response({
            "return_code": 0, "acnt_evlt_remn_indv_tot": []}), response({
            "return_code": 20, "return_msg": "매도가능수량 부족"})],
            ["--mode", "cases", "--case", "unheld-sell", "--execute"])
        self.assertEqual(result, 0)
        self.assertEqual(requests[-1].get_header("Api-id"), "kt10001")
        self.assertEqual(json.loads(requests[-1].data)["ord_qty"], "1")

    def test_invalid_stock_case_checks_lookup_before_order(self):
        result, requests = self.run_verify([auth(), stock(), response({
            "return_code": 0, "stk_cd": "", "stk_nm": "", "cur_prc": ""}), response({
            "return_code": 7, "return_msg": "종목 정보 없음"})],
            ["--mode", "cases", "--case", "invalid-stock", "--invalid-stock", "999999", "--execute"])
        self.assertEqual(result, 0)
        self.assertEqual(json.loads(requests[-1].data)["stk_cd"], "999999")

    def test_quote_failure_and_price_outside_range_prevent_order(self):
        for payload in [{"return_code": 7}, {"return_code": 0, "stk_cd": "005930", "stk_nm": "삼성전자",
                                            "cur_prc": "300000", "lst_pric": "122900", "upl_pric": "228000"}]:
            with self.subTest(payload=payload):
                self.log.unlink(missing_ok=True)
                result, requests = self.run_verify([auth(), response(payload)], ["--mode", "excess", "--execute"])
                self.assertEqual(result, 1)
                self.assertEqual(len(requests), 2)

    def test_credentials_use_selected_file_and_reject_live_url(self):
        with patch.dict(os.environ, {"KIWOOM_APP_KEY": "wrong-account", "KIWOOM_SECRET_KEY": "wrong-secret"}):
            self.assertEqual(verify.credentials(self.env), ("verify-key", "verify-secret"))
        self.env.write_text('KIWOOM_APP_KEY=verify-key\nKIWOOM_SECRET_KEY=verify-secret\n'
                            'KIWOOM_BASE_URL=https://api.kiwoom.com\n')
        result, requests = self.run_verify([], ["--mode", "excess"])
        self.assertEqual(result, 1)
        self.assertEqual(requests, [])

    def test_logs_redact_credentials_echoed_by_queries(self):
        payload = {"return_code": 0, "return_msg": "verify-key verify-secret verify-token",
                   "aplc_rt": "20%", "profa_20ord_alowq": "294", "token": "ignored-field"}
        self.run_verify([auth(), stock(), response(payload)], ["--mode", "excess"])
        for secret in ("verify-key", "verify-secret", "verify-token", "ignored-field"):
            self.assertNotIn(secret, self.log.read_text())


if __name__ == "__main__":
    unittest.main()
