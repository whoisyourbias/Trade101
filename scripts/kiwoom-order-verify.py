#!/usr/bin/env python3
"""모의 주문 검증의 사전 조회와 케이스 실행. --execute가 없으면 주문하지 않는다."""

import argparse
import importlib.util
import json
import os
from pathlib import Path
import re
import shlex
import sys
import time
from urllib.error import HTTPError


ROOT = Path(__file__).resolve().parents[1]
SPEC = importlib.util.spec_from_file_location("order_probe", Path(__file__).with_name("kiwoom-order-probe.py"))
probe = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(probe)
LOG_DIR = ROOT / ".local/kiwoom-order-probe"
ERROR_CASES = tuple(name for name in probe.CASES if name not in (
    "normal-buy", "normal-sell", "insufficient-funds"))
LIMIT_FIELDS = ["stk_profa_rt", "profa_rt", "aplc_rt", "min_ord_alowq", "min_ord_alow_amt"] + [
    f"profa_{rate}ord_alowq" for rate in (20, 30, 40, 50, 60, 100)]


class VerificationError(Exception):
    pass


def credentials(env_file):
    path = env_file if env_file is not None else ROOT / ".env"
    if env_file is not None or path.exists():
        values = {}
        for line in path.read_text(encoding="utf-8").splitlines():
            match = re.match(r"\s*(?:export\s+)?(KIWOOM_APP_KEY|KIWOOM_SECRET_KEY|KIWOOM_BASE_URL)\s*=\s*(.*)", line)
            if match:
                try:
                    parts = shlex.split(match[2], comments=True)
                except ValueError:
                    raise VerificationError(".env의 키움 설정 형식을 확인하세요.") from None
                if len(parts) > 1:
                    raise VerificationError(".env의 키움 설정 형식을 확인하세요.")
                values[match[1]] = parts[0] if parts else ""
    else:
        values = {name: os.environ.get(name, "") for name in (
            "KIWOOM_APP_KEY", "KIWOOM_SECRET_KEY", "KIWOOM_BASE_URL")}
    if values.get("KIWOOM_BASE_URL", probe.BASE_URL).rstrip("/") != probe.BASE_URL:
        raise VerificationError("모의투자 주소 설정을 확인하세요. 전송하지 않았습니다.")
    key, secret = values.get("KIWOOM_APP_KEY", ""), values.get("KIWOOM_SECRET_KEY", "")
    if not key.strip() or not secret.strip():
        raise VerificationError("KIWOOM_APP_KEY와 KIWOOM_SECRET_KEY가 필요합니다.")
    return key, secret


class Session:
    def __init__(self, key, secret, output):
        self.output = output
        self.secrets = [key, secret]
        self.opener = probe.build_opener(probe.ProxyHandler({}), probe.NoRedirect())
        self.continuation = None
        status, payload, error = probe.post(self, "/oauth2/token", {
            "grant_type": "client_credentials", "appkey": key, "secretkey": secret})
        token = payload.get("token")
        if error or status != 200 or str(payload.get("return_code")) != "0" or not isinstance(token, str) or not token.strip():
            raise VerificationError("토큰 발급 실패. 주문을 전송하지 않았습니다.")
        self.token = token
        self.secrets.append(token)

    def open(self, request, timeout):
        try:
            response = self.opener.open(request, timeout=timeout)
        except HTTPError as error:
            response = error
        self.continuation = response.headers.get("cont-yn")
        return response

    def record(self, record):
        probe.write_record(self.output, record, self.secrets)
        print(json.dumps(probe.redact(record, self.secrets), ensure_ascii=False))

    def query(self, api_id, path, body, fields):
        time.sleep(1.1)
        status, payload, error = probe.post(self, path, body, api_id, self.token)
        self.record({"event": "preflight", "checked_at": probe.now(), "api_id": api_id,
                     "request": body, "http_status": status, "return_code": payload.get("return_code"),
                     "return_msg": payload.get("return_msg"), "response_error": error,
                     "values": {field: payload.get(field) for field in fields}})
        if error or status != 200 or str(payload.get("return_code")) != "0":
            raise VerificationError("사전 조회 실패. 주문을 전송하지 않았습니다.")
        return payload


def stock_price(session, stock):
    payload = session.query("ka10001", "/api/dostk/stkinfo", {"stk_cd": stock},
                            ("stk_cd", "stk_nm", "cur_prc", "lst_pric", "upl_pric"))
    if payload.get("stk_cd") != stock or not payload.get("stk_nm"):
        raise VerificationError("기준 종목을 확인하지 못했습니다.")
    try:
        values = [payload[field] for field in ("cur_prc", "lst_pric", "upl_pric")]
        if any(not isinstance(value, str) or not re.fullmatch(r"[+-]?[0-9]+", value) for value in values):
            raise ValueError
        price, lower, upper = (abs(int(value)) for value in values)
    except (KeyError, TypeError, ValueError):
        raise VerificationError("현재가·상하한가를 확인하지 못했습니다.") from None
    if not 0 < lower <= price <= upper or len(str(price)) > 10:
        raise VerificationError("기준 가격이 조회 범위를 벗어났습니다.")
    return price


def excess_calculation(limits, price):
    rate = str(limits.get("aplc_rt") or "").strip()
    if not re.fullmatch(r"(20|30|40|50|60|100)%?", rate):
        raise VerificationError("적용 증거금률을 확인하지 못했습니다.")
    field = f"profa_{rate.rstrip('%')}ord_alowq"
    raw = limits.get(field)
    if not isinstance(raw, str) or not re.fullmatch(r"[0-9]+", raw.strip()) or int(raw) <= 0:
        raise VerificationError("적용 증거금률의 주문가능수량을 확인하지 못했습니다.")
    available = int(raw)
    quantity = available * 2
    if len(str(quantity)) > 12:
        raise VerificationError("2배 수량이 주문수량 필드 길이를 초과합니다.")
    return {"event": "calculation", "aplc_rt": rate, "selected_field": field,
            "available_qty": available, "multiplier": 2, "order_qty": quantity,
            "price": price, "order_amount": price * quantity}


def confirm_unheld(session, stock):
    payload = session.query("kt00018", "/api/dostk/acnt", {"qry_tp": "1", "dmst_stex_tp": "KRX"}, ())
    rows = payload.get("acnt_evlt_remn_indv_tot")
    if not isinstance(rows, list) or session.continuation == "Y":
        raise VerificationError("전체 잔고 확인이 필요합니다. 미보유 매도를 전송하지 않습니다.")
    matches = []
    for row in rows:
        if not isinstance(row, dict) or not isinstance(row.get("stk_cd"), str):
            raise VerificationError("잔고 항목을 해석하지 못했습니다.")
        if row["stk_cd"].removeprefix("A") == stock:
            matches.append({field: row.get(field) for field in ("stk_cd", "rmnd_qty", "trde_able_qty")})
    session.record({"event": "balance_check", "checked_at": probe.now(), "stock": stock,
                    "has_more": False, "matching_rows": matches})
    for row in matches:
        raw = row.get("rmnd_qty")
        if not isinstance(raw, str) or not re.fullmatch(r"[0-9]+", raw.strip()) or int(raw) != 0:
            raise VerificationError("기준 종목이 미보유임을 확인하지 못했습니다.")


def prepare(session, args, parser):
    price = stock_price(session, args.stock)
    conditions = {"operator": args.conditions, "stock": args.stock, "price": price}
    if args.mode == "excess":
        limits = session.query("kt00011", "/api/dostk/acnt", {"stk_cd": args.stock, "uv": str(price)}, LIMIT_FIELDS)
        calculation = excess_calculation(limits, price)
        session.record(calculation)
        args.case = ["insufficient-funds"]
        args.excess_qty = str(calculation["order_qty"])
        conditions.update(calculation)
    else:
        if "invalid-stock" in args.case:
            invalid = session.query("ka10001", "/api/dostk/stkinfo", {"stk_cd": args.invalid_stock},
                                    ("stk_cd", "stk_nm", "cur_prc"))
            if invalid.get("stk_nm"):
                raise VerificationError("오류 검증 대상 종목의 종목명이 조회됐습니다. 전송하지 않습니다.")
        if "unheld-sell" in args.case:
            confirm_unheld(session, args.stock)
    args.price = str(price)
    args.unheld_stock = args.stock
    cases = probe.build_cases(args, parser)
    session.record({"event": "plan", "execute_requested": args.execute, "conditions": conditions, "cases": cases})
    return cases, json.dumps(conditions, ensure_ascii=False)


def mark_attempt(path, log_path):
    path.parent.mkdir(parents=True, exist_ok=True)
    try:
        descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    except FileExistsError:
        raise VerificationError("초과 주문 시도 기록이 있습니다. 주문 내역과 기존 기록을 확인하세요.") from None
    with os.fdopen(descriptor, "w", encoding="utf-8") as output:
        output.write(str(log_path.resolve()))
        output.flush()
        os.fsync(output.fileno())


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=("cases", "excess"), required=True)
    parser.add_argument("--stock", default="005930")
    parser.add_argument("--case", action="append", choices=ERROR_CASES)
    parser.add_argument("--invalid-stock", help="invalid-stock 케이스의 종목코드")
    parser.add_argument("--env-file", type=Path, help="기본: 저장소 루트 .env, 없으면 환경변수")
    parser.add_argument("--conditions", default="", help="당시 장 상태와 확인 조건. 비밀값 입력 금지")
    parser.add_argument("--execute", action="store_true", help="조회 후 실제 모의 주문 전송")
    parser.add_argument("--output", type=Path, help="새 JSONL 기록 경로")
    parser.add_argument("--attempt-file", type=Path, default=LOG_DIR / "excess-buy.attempted",
                        help="초과 매수 중복 시도 방지 파일. 자동 삭제하지 않음")
    args = parser.parse_args(argv)
    if args.mode == "cases":
        if not args.case or len(args.case) != len(set(args.case)):
            parser.error("cases 모드는 중복 없는 --case 선택이 필요합니다.")
        if "invalid-stock" in args.case and not args.invalid_stock:
            parser.error("invalid-stock에는 --invalid-stock이 필요합니다.")
    elif args.case or args.invalid_stock:
        parser.error("excess 모드는 선택 케이스와 분리해 실행하세요.")
    args.excess_qty = None
    log_path = args.output or LOG_DIR / (
        "verify-" + probe.datetime.now(probe.ZoneInfo("Asia/Seoul")).strftime("%Y%m%d-%H%M%S-%f") + ".jsonl")
    try:
        key, secret = credentials(args.env_file)
        if args.mode == "excess" and args.execute and args.attempt_file.exists():
            raise VerificationError("초과 주문 시도 기록이 있습니다. 주문 내역과 기존 기록을 확인하세요.")
        log_path.parent.mkdir(parents=True, exist_ok=True)
        descriptor = os.open(log_path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(descriptor, "w", encoding="utf-8") as output:
            session = Session(key, secret, output)
            cases, conditions = prepare(session, args, parser)
            if not args.execute:
                print("사전 조회 완료. 주문은 전송하지 않았습니다.")
                return 0
            if args.mode == "excess":
                mark_attempt(args.attempt_file, log_path)
            return probe.collect(session, cases, session.token, output, conditions, session.secrets)
    except VerificationError as error:
        print(str(error), file=sys.stderr)
        return 1
    except (OSError, UnicodeError):
        print("파일 처리 실패. 재실행 전에 기록과 주문 내역을 확인하세요.", file=sys.stderr)
        return 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except KeyboardInterrupt:
        print("중단됨. 마지막 요청의 접수 여부는 주문 내역에서 확인하세요.", file=sys.stderr)
        sys.exit(130)
