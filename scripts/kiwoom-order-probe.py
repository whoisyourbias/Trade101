#!/usr/bin/env python3
"""키움 국내 모의투자 주문 응답 수집. 기본 동작은 네트워크 없는 미리보기다."""

import argparse
from datetime import datetime
import json
import os
from pathlib import Path
import sys
import time
from urllib.error import HTTPError
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener
from zoneinfo import ZoneInfo


BASE_URL = "https://mockapi.kiwoom.com"
ORDER_PATH = "/api/dostk/ordr"
CASES = (
    "invalid-stock", "qty-zero", "qty-negative", "qty-fractional",
    "price-missing", "price-zero", "price-negative", "price-fractional",
    "price-text", "insufficient-funds", "unheld-sell", "outside-hours",
    "normal-buy", "normal-sell",
)


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        # 인증정보 전달과 예상하지 못한 주문 재전송을 막는다.
        return None


def now():
    return datetime.now(ZoneInfo("Asia/Seoul")).isoformat()


def redact(value, secrets):
    if isinstance(value, str):
        for secret in sorted(filter(None, secrets), key=len, reverse=True):
            value = value.replace(secret, "[REDACTED]")
        return value
    if isinstance(value, dict):
        return {key: redact(item, secrets) for key, item in value.items()}
    if isinstance(value, list):
        return [redact(item, secrets) for item in value]
    return value


def post(opener, path, body, api_id=None, token=None):
    headers = {"Content-Type": "application/json;charset=UTF-8"}
    if api_id:
        headers["api-id"] = api_id
        headers["authorization"] = f"Bearer {token}"
    request = Request(BASE_URL + path, json.dumps(body).encode("utf-8"), headers, method="POST")
    status = None
    try:
        try:
            response = opener.open(request, timeout=15)
        except HTTPError as error:
            response = error
        with response:
            status = response.code
            raw = response.read()
        payload = json.loads(raw)
        if not isinstance(payload, dict):
            return status, {}, "NonObjectResponse"
        return status, payload, None
    except Exception as error:
        # 예외 메시지·원문 응답에는 비밀값이 포함될 수 있어 종류만 남긴다.
        return status, {}, type(error).__name__


def build_cases(args, parser):
    body = {"dmst_stex_tp": "KRX", "stk_cd": args.stock,
            "ord_qty": "1", "ord_uv": args.price, "trde_tp": "0"}
    result = []
    for name in args.case:
        request = dict(body)
        api_id = "kt10000"
        if name == "invalid-stock":
            if not args.invalid_stock:
                parser.error("invalid-stock에는 --invalid-stock이 필요합니다.")
            request["stk_cd"] = args.invalid_stock
        elif name.startswith("qty-"):
            request["ord_qty"] = {"qty-zero": "0", "qty-negative": "-1", "qty-fractional": "0.5"}[name]
        elif name == "price-missing":
            del request["ord_uv"]
        elif name.startswith("price-"):
            request["ord_uv"] = {"price-zero": "0", "price-negative": "-1",
                                 "price-fractional": "0.5", "price-text": "invalid"}[name]
        elif name == "insufficient-funds":
            if not args.excess_qty:
                parser.error("insufficient-funds에는 --excess-qty가 필요합니다.")
            request["ord_qty"] = args.excess_qty
        elif name == "unheld-sell":
            if not args.unheld_stock:
                parser.error("unheld-sell에는 --unheld-stock이 필요합니다.")
            request["stk_cd"] = args.unheld_stock
            api_id = "kt10001"
        elif name == "normal-sell":
            api_id = "kt10001"
        result.append({"case": name, "api_id": api_id, "request": request})
    return result


def stop_reason(status, payload, error):
    # 0-padding된 값도 주문번호 원문이 존재하면 후속 주문을 중단한다.
    order_number = payload.get("ord_no")
    if order_number is not None and str(order_number).strip():
        return "order_number_returned"
    if error:
        return "response_unknown"
    code = payload.get("return_code")
    if (isinstance(code, bool) or not isinstance(code, (str, int))
            or not str(code).strip() or not isinstance(payload.get("return_msg"), str)):
        return "response_unknown"
    if str(code).strip() == "0":
        return "success_without_order_number"
    if status is None or 300 <= status < 400:
        return "response_unknown"
    return None


def write_record(output, record, secrets):
    output.write(json.dumps(redact(record, secrets), ensure_ascii=False) + "\n")
    output.flush()
    os.fsync(output.fileno())


def collect(opener, cases, token, output, conditions, secrets):
    for case in cases:
        # OAuth 호출 직후 및 주문 사이에도 1초 이상 간격을 둔다. 재시도는 없다.
        time.sleep(1.1)
        record = {**case, "environment": "mock", "base_url": BASE_URL,
                  "path": ORDER_PATH, "conditions": conditions,
                  "requested_at": now(), "http_status": None,
                  "return_code": None, "return_msg": None, "ord_no": None}
        # 전송 전에 기록을 확정해 강제 종료 시에도 시도했을 수 있는 요청을 남긴다.
        write_record(output, {**record, "event": "before_send"}, secrets)
        status, payload, error = post(opener, ORDER_PATH, case["request"], case["api_id"], token)
        reason = stop_reason(status, payload, error)
        record.update(event="response", received_at=now(), http_status=status,
                      return_code=payload.get("return_code"), return_msg=payload.get("return_msg"),
                      ord_no=payload.get("ord_no"), response_error=error, stop_reason=reason)
        write_record(output, record, secrets)
        print(f"{case['case']}: HTTP {status}; 기록 완료")
        if reason:
            print(f"중단: {reason}. 계좌 주문 내역을 확인하세요.", file=sys.stderr)
            return 2
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--case", action="append", choices=CASES, required=True,
                        help="선택 순서대로 실행. 여러 번 지정 가능하며 중복은 불가")
    parser.add_argument("--stock", required=True, help="검증 기준 종목코드")
    parser.add_argument("--price", required=True, help="기준 지정가(원). 유효 호가를 직접 확인")
    parser.add_argument("--invalid-stock", help="존재하지 않음을 확인한 종목코드")
    parser.add_argument("--unheld-stock", help="미보유임을 확인한 종목코드")
    parser.add_argument("--excess-qty", help="주문가능금액을 초과하도록 확인한 수량")
    parser.add_argument("--conditions", required=True,
                        help="당시 장 상태·주문가능금액·보유수량·확인 시각 등. 비밀값 입력 금지")
    parser.add_argument("--execute", action="store_true", help="실제 모의투자 서버로 전송")
    parser.add_argument("--output", type=Path, help="새 JSONL 파일 경로. 기존 파일 덮어쓰기 불가")
    args = parser.parse_args(argv)
    if len(set(args.case)) != len(args.case):
        parser.error("동일 케이스를 중복 선택할 수 없습니다.")
    if any(name.startswith("normal-") for name in args.case) and len(args.case) != 1:
        parser.error("정상 주문은 다른 케이스와 분리하여 단독 실행하세요.")
    cases = build_cases(args, parser)
    key, secret = os.environ.get("KIWOOM_APP_KEY", ""), os.environ.get("KIWOOM_SECRET_KEY", "")
    secrets = [key, secret]
    if not args.execute:
        print(json.dumps(redact({"mode": "preview", "base_url": BASE_URL,
                                 "conditions": args.conditions, "cases": cases}, secrets),
                         ensure_ascii=False, indent=2))
        return 0
    if not key.strip() or not secret.strip():
        parser.error("KIWOOM_APP_KEY와 KIWOOM_SECRET_KEY 환경변수가 필요합니다.")
    output_path = args.output or Path(".local/kiwoom-order-probe") / (
        datetime.now(ZoneInfo("Asia/Seoul")).strftime("%Y%m%d-%H%M%S-%f") + ".jsonl")
    try:
        output_path.parent.mkdir(parents=True, exist_ok=True)
        descriptor = os.open(output_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(descriptor, "w", encoding="utf-8") as output:
            # 환경 프록시 및 리다이렉트로 다른 호스트에 키를 전달하지 않는다.
            opener = build_opener(ProxyHandler({}), NoRedirect())
            status, payload, error = post(opener, "/oauth2/token", {
                "grant_type": "client_credentials", "appkey": key, "secretkey": secret})
            token = payload.get("token")
            if (error or status != 200 or str(payload.get("return_code")) != "0"
                    or not isinstance(token, str) or not token.strip()):
                print("토큰 발급 실패. 주문은 전송하지 않았습니다.", file=sys.stderr)
                return 1
            secrets.append(token)
            return collect(opener, cases, token, output, args.conditions, secrets)
    except OSError:
        print("기록 파일 생성·저장 또는 네트워크 처리 실패. 자동 재실행하지 말고 파일과 주문 내역을 확인하세요.",
              file=sys.stderr)
        return 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except KeyboardInterrupt:
        print("중단됨. 마지막 요청의 접수 여부는 주문 내역에서 확인하세요.", file=sys.stderr)
        sys.exit(130)
