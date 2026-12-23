#!/usr/bin/env bash
# 배포 후보는 main에 push한 CI 한 번에서 필수 검사 두 개를 모두 통과해야 한다.
set -euo pipefail

[[ $SHA =~ ^[0-9a-f]{40}$ ]] || { echo "::error::전체 커밋 SHA를 입력하세요"; exit 1; }
git merge-base --is-ancestor "$SHA" origin/main || { echo "::error::main에 있는 커밋만 배포합니다"; exit 1; }
git cat-file -e "$SHA:deploy/staging/activate.sh" || { echo "::error::자동 배포 도입 이전 커밋입니다"; exit 1; }

api="repos/$GITHUB_REPOSITORY/actions"
run=$(gh api "$api/workflows/ci.yml/runs?event=push&branch=main&head_sha=$SHA&per_page=1" |
  jq -er --arg sha "$SHA" '.workflow_runs[0] |
    select(.head_sha == $sha and .event == "push" and .head_branch == "main" and .conclusion == "success") | .id')
if [[ -n ${TRIGGER_RUN_ID:-} ]]; then
  [[ $run == "$TRIGGER_RUN_ID" && $SHA == "$(git rev-parse origin/main)" ]] ||
    { echo "::error::최신 main의 CI 실행이 아닙니다"; exit 1; }
fi
gh api "$api/runs/$run/jobs?filter=latest&per_page=100" |
  jq -e '[.jobs[] | select(.name == "Backend" or .name == "Frontend")] |
    (map(.name) | sort) == ["Backend", "Frontend"] and all(.conclusion == "success")' >/dev/null ||
  { echo "::error::필수 검사 두 개를 모두 통과해야 합니다"; exit 1; }
echo "CI 통과 https://github.com/$GITHUB_REPOSITORY/actions/runs/$run"
