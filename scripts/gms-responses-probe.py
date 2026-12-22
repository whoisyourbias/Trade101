#!/usr/bin/env python3
"""GMS Responses API의 지시문·구조화 출력 지원 여부 관찰. 기본 동작은 네트워크 없는 미리보기다."""

import argparse
import json
import os
from pathlib import Path
import sys
from urllib.error import HTTPError, URLError
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener


DEFAULT_MODEL = "gpt-6-luna"
TIMEOUT_SECONDS = 30
CASES = ("basic", "instructions", "json-schema")

# 비민감 고정 문장만 보낸다. 회원 데이터·실제 계좌 정보를 넣지 않는다.
QUESTION = "지정가 주문이 무엇인지 한 문장으로 설명해 주세요."
INSTRUCTIONS = "당신은 주식 입문자를 돕는 튜터입니다. 반드시 존댓말(~해요)로 답하고 종목명은 쓰지 않습니다."
SCHEMA = {
    "type": "object",
    "additionalProperties": False,
    "required": ["summary", "advice"],
    "properties": {
        "summary": {"type": "string"},
        "advice": {"type": ["string", "null"]},
    },
}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        # 리다이렉트 대상에 인증 헤더가 전달되지 않게 한다.
        return None


def read_env_file(path):
    values = {}
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def load_settings(env_file):
    source = read_env_file(env_file) if env_file else os.environ
    settings = {
        "api_key": source.get("GMS_API_KEY", ""),
        "base_url": source.get("GMS_BASE_URL", ""),
        "model": source.get("GMS_MODEL") or DEFAULT_MODEL,
    }
    if not settings["base_url"].startswith("https://"):
        raise ValueError("GMS_BASE_URL은 https:// 주소여야 합니다")
    return settings


def build_body(case, model):
    body = {"model": model, "input": QUESTION, "store": False}
    if case in ("instructions", "json-schema"):
        body["instructions"] = INSTRUCTIONS
    if case == "json-schema":
        body["input"] = QUESTION + " summary에 설명을, advice에 확인해 볼 점 하나를 담아 주세요."
        body["text"] = {"format": {"type": "json_schema", "name": "probe_answer", "strict": True, "schema": SCHEMA}}
    return body


def responses_url(base_url):
    return base_url.rstrip("/") + "/responses"


def output_text(payload):
    texts = []
    for item in payload.get("output") or []:
        if item.get("type") != "message":
            continue
        for content in item.get("content") or []:
            if content.get("type") == "output_text":
                texts.append(content.get("text", ""))
    return "".join(texts)


def redact(value, secret):
    if secret and isinstance(value, str):
        return value.replace(secret, "[REDACTED]")
    return value


def summarize_success(case, payload):
    text = output_text(payload)
    result = {
        "case": case,
        "http_status": 200,
        "response_status": payload.get("status"),
        "echoed_instructions": payload.get("instructions") is not None,
        "echoed_text_format": (payload.get("text") or {}).get("format", {}).get("type"),
        "usage": payload.get("usage"),
        "output_text": text,
    }
    if case == "json-schema":
        try:
            parsed = json.loads(text)
            result["json_parsed"] = True
            result["json_keys"] = sorted(parsed) if isinstance(parsed, dict) else None
        except json.JSONDecodeError:
            result["json_parsed"] = False
    return result


def summarize_error(case, status, raw):
    result = {"case": case, "http_status": status}
    try:
        error = json.loads(raw).get("error") or {}
        # 미지원 파라미터를 구분하려면 오류의 유형·코드·메시지가 필요하다.
        result["error"] = {key: error.get(key) for key in ("type", "code", "param", "message")}
    except (json.JSONDecodeError, AttributeError):
        result["error_body_prefix"] = raw[:300]
    return result


def send(opener, settings, case):
    body = build_body(case, settings["model"])
    request = Request(
        responses_url(settings["base_url"]),
        data=json.dumps(body).encode("utf-8"),
        headers={"Authorization": "Bearer " + settings["api_key"], "Content-Type": "application/json"},
        method="POST",
    )
    try:
        with opener.open(request, timeout=TIMEOUT_SECONDS) as response:
            return summarize_success(case, json.loads(response.read().decode("utf-8")))
    except HTTPError as error:
        return summarize_error(case, error.code, error.read().decode("utf-8", "replace"))
    except (URLError, TimeoutError) as error:
        return {"case": case, "transport_error": type(error).__name__}


def parse_args(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--case", action="append", choices=CASES, help="관찰할 케이스. 생략하면 전체")
    parser.add_argument("--env-file", help="GMS_API_KEY·GMS_BASE_URL·GMS_MODEL을 읽을 파일. 생략하면 환경 변수")
    parser.add_argument("--execute", action="store_true", help="실제로 요청을 보낸다. 없으면 본문만 미리 본다")
    return parser.parse_args(argv)


def main(argv=None, opener=None):
    args = parse_args(argv)
    cases = list(dict.fromkeys(args.case or CASES))
    try:
        settings = load_settings(args.env_file)
    except (OSError, ValueError) as error:
        print(f"설정 오류: {error}", file=sys.stderr)
        return 1

    if not args.execute:
        for case in cases:
            print(json.dumps({"case": case, "preview": build_body(case, settings["model"])}, ensure_ascii=False))
        return 0

    if not settings["api_key"]:
        print("설정 오류: GMS_API_KEY가 없습니다", file=sys.stderr)
        return 1
    opener = opener or build_opener(ProxyHandler({}), NoRedirect())
    for case in cases:
        result = send(opener, settings, case)
        line = redact(json.dumps(result, ensure_ascii=False), settings["api_key"])
        print(line)
    return 0


if __name__ == "__main__":
    sys.exit(main())
