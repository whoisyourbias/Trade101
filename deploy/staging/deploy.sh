#!/usr/bin/env bash
# 스테이징 서버에서 root로 실행한다.
#   deploy.sh <앱 버전> <웹 버전>   배포하고, 확인에 실패하면 직전 버전으로 되돌린다
#   deploy.sh restart              현재 버전을 다시 띄운다 (재부팅, 비밀값 변경)
# 출력은 공개되는 GitHub Actions 로그에 남으므로 앱 로그를 출력하지 않는다.
set -euo pipefail
export HOME=${HOME:-/root}

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
state=/opt/trade101
runtime=/run/trade101
log=$state/last-deploy.log

set -a
# shellcheck disable=SC1091
. "$state/server.env"
set +a

render_secrets() {
  install -d -m 755 "$runtime"
  SECRETS_VERSION=$(aws secretsmanager get-secret-value --region "$AWS_REGION" \
    --secret-id "$TRADE101_SECRET_ID" --output json | python3 "$here/render_secrets.py" "$runtime/secrets.properties")
  export SECRETS_VERSION
}

login_registry() {
  if [[ $IMAGE_REGISTRY == *.dkr.ecr.*.amazonaws.com ]]; then
    aws ecr get-login-password --region "$AWS_REGION" \
      | docker login --username AWS --password-stdin "$IMAGE_REGISTRY" >/dev/null 2>&1
  fi
}

start() {
  export APP_VERSION=$1 WEB_VERSION=$2
  docker compose -f "$here/compose.yml" up -d --quiet-pull --wait --wait-timeout 180 >/dev/null 2>>"$log" \
    && curl -fsS -o /dev/null --max-time 10 --retry 5 --retry-delay 2 --retry-all-errors \
      --resolve "$TRADE101_HOST:443:127.0.0.1" "https://$TRADE101_HOST/api/health" 2>>"$log"
}

current=()
if [[ -f $state/current ]]; then
  read -r -a current <"$state/current"
fi

if [[ ${1:-} == restart && $# -eq 1 ]]; then
  if [[ ${#current[@]} -ne 2 ]]; then
    echo "아직 배포한 버전이 없습니다" >&2
    exit 1
  fi
  target=("${current[@]}")
elif [[ $# -eq 2 ]]; then
  target=("$1" "$2")
else
  echo "사용법: deploy.sh <앱 버전> <웹 버전> | deploy.sh restart" >&2
  exit 2
fi

render_secrets
login_registry
: >"$log"

if start "${target[@]}"; then
  echo "${target[*]}" >"$state/current"
  echo "배포 완료: app=${target[0]} web=${target[1]}"
  exit 0
fi

# 되돌리면 실패한 컨테이너가 사라지므로 로그를 먼저 남긴다.
docker compose -f "$here/compose.yml" logs --no-color --tail 300 >>"$log" 2>&1 || true
echo "배포 실패: app=${target[0]} web=${target[1]}. 서버의 $log를 확인하세요" >&2
if [[ ${#current[@]} -eq 2 && ${current[*]} != "${target[*]}" ]]; then
  if start "${current[@]}"; then
    echo "직전 버전으로 되돌렸습니다: app=${current[0]} web=${current[1]}" >&2
  else
    echo "직전 버전도 기동하지 못했습니다" >&2
  fi
fi
exit 1
