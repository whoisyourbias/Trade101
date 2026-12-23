#!/usr/bin/env bash
# SSM 배포 문서가 /opt/trade101에서 잠금을 잡고 실행한다.
set -euo pipefail

sha=$1
incoming=$(cd "$(dirname "$0")" && pwd)
release=$(dirname "$(dirname "$incoming")")
live=repo/deploy/staging
app=$(git -C source rev-parse "$sha:backend")
web=$(git -C source rev-parse "$sha:frontend")

# 최초 수동 배포의 파일도 보존한다. 실패하면 부팅 서비스가 다시 이전 구성을 읽어야 한다.
mv "$live" "$release/previous"
restore() {
  if [[ -d $live ]]; then
    mv "$live" "$release/failed"
  fi
  mv "$release/previous" "$live"
}
trap restore EXIT
mv "$incoming" "$live"
"$live/deploy.sh" "${app:0:16}" "${web:0:16}"
trap - EXIT
echo "$sha" > revision
