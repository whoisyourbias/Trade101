#!/usr/bin/env python3
"""Secrets Manager 응답을 검사해 Spring이 읽는 properties 파일로 쓴다.

사용법: aws secretsmanager get-secret-value ... --output json | render_secrets.py <출력 경로>
성공하면 비밀값의 버전 ID를 출력한다. 오류에는 항목 이름만 남기고 값은 남기지 않는다.
"""
import base64
import binascii
import json
import os
import sys

APP_UID = 10001
REQUIRED = (
    "DB_HOST", "DB_NAME", "DB_USERNAME", "DB_PASSWORD",
    "KIWOOM_APP_KEY", "KIWOOM_SECRET_KEY",
    "TRADE101_MEMBER_ENCRYPTION_KEY", "TRADE101_MEMBER_FINGERPRINT_KEY",
)
OPTIONAL = (
    "DB_PORT", "GMS_BASE_URL", "GMS_API_KEY",
    "TRADE101_MEMBER_ENCRYPTION_KEY_ID", "TRADE101_MEMBER_PREVIOUS_ENCRYPTION_KEYS",
)
AES_KEYS = ("TRADE101_MEMBER_ENCRYPTION_KEY", "TRADE101_MEMBER_FINGERPRINT_KEY")


def is_aes_key(value):
    try:
        return len(base64.b64decode(value, validate=True)) == 32
    except (binascii.Error, ValueError):
        return False


def find_problems(secrets):
    problems = [f"{name}: 값이 없습니다" for name in REQUIRED if not secrets.get(name)]
    problems += [f"{name}: 알 수 없는 항목입니다" for name in secrets if name not in REQUIRED + OPTIONAL]
    for name, value in secrets.items():
        if not isinstance(value, str):
            problems.append(f"{name}: 문자열이어야 합니다")
        elif value != value.strip() or not value.isascii() or (value and not value.isprintable()):
            problems.append(f"{name}: 앞뒤 공백, 줄바꿈 또는 ASCII가 아닌 문자가 있습니다")
        elif "${" in value:
            problems.append(f"{name}: Spring이 치환하는 '${{'를 쓸 수 없습니다")
        elif name in AES_KEYS and value and not is_aes_key(value):
            problems.append(f"{name}: 32바이트 Base64 값이어야 합니다 (openssl rand -base64 32)")
    return problems


def to_properties(secrets):
    lines = (f"{name}={value}".replace("\\", "\\\\") for name, value in sorted(secrets.items()))
    return "\n".join(lines) + "\n"


def write_private(path, content):
    temporary = path + ".tmp"
    if os.path.exists(temporary):
        os.remove(temporary)
    descriptor = os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o400)
    with os.fdopen(descriptor, "w", encoding="ascii") as file:
        file.write(content)
    os.chown(temporary, APP_UID, APP_UID)
    os.replace(temporary, path)


def main():
    response = json.load(sys.stdin)
    try:
        secrets = json.loads(response["SecretString"])
    except ValueError:
        sys.exit("비밀값이 JSON 형식이 아닙니다")
    if not isinstance(secrets, dict):
        sys.exit("비밀값이 이름과 값의 묶음이 아닙니다")
    problems = find_problems(secrets)
    if problems:
        sys.exit("비밀값을 확인하세요\n" + "\n".join(f"- {problem}" for problem in problems))
    write_private(sys.argv[1], to_properties(secrets))
    print(response["VersionId"])


if __name__ == "__main__":
    main()
