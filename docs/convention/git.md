# Git 협업 규칙

## 원칙

- 작업은 항상 이슈에서 시작하고, 변경은 PR로만 `main`에 들어갑니다.
- `main`에는 직접 push할 수 없습니다. 관리자도 예외가 없습니다. (저장소 최초 커밋만 예외)
- 머지 방식은 Squash and merge 하나뿐입니다. merge commit과 rebase merge는 꺼져 있습니다.
- 비밀값(`.env`, 키움 앱키/시크릿키, DB 비밀번호)은 절대 커밋하지 않습니다. `.env.example`만 커밋합니다.

## 브랜치 이름

```
<type>/<이슈번호>-<영문-슬러그>
```

예: `chore/16-backend-setup`, `feat/20-order-api`

type은 `feat`, `fix`, `chore`, `docs`, `refactor`, `test` 중 하나를 씁니다.

## 커밋·PR 제목

```
<type>: <한글 요약> (#이슈번호)
```

예: `chore: 백엔드 프로젝트 세팅 (#16)`

- Squash and merge 시 커밋 메시지는 PR 제목과 PR 본문이 됩니다. PR 제목을 위 형식으로 맞춥니다.
- PR 본문에 `Closes #이슈번호`를 적어 머지되면 이슈가 닫히게 합니다.

## 작업 흐름

1. 이슈를 만듭니다. (기능/버그 템플릿 사용)
2. `main`에서 브랜치를 만듭니다. 이름은 위 규칙을 따릅니다.
3. 작업하고 push한 뒤 PR을 만듭니다. 본문에 `Closes #이슈번호`를 넣습니다.
4. 상대방이 리뷰하고 승인(Approve) 1건을 남깁니다.
5. 승인되면 Squash and merge 합니다.
6. 머지된 브랜치는 자동으로 삭제됩니다.

## 리뷰 반영 시 주의

리뷰를 반영해 새 커밋을 push하면 기존 승인이 초기화됩니다.
수정 후 상대방에게 다시 승인을 요청하세요.

## main이 앞서 나갔을 때

PR 브랜치가 `main`보다 뒤처졌다면 rebase나 force-push 없이 merge로 따라잡습니다.

```bash
git fetch && git merge origin/main
git push
```

`main`의 선형 히스토리는 Squash and merge가 보장하므로 PR 브랜치에 merge 커밋이 있어도 괜찮습니다.
push하면 기존 승인이 초기화되므로 상대방에게 다시 리뷰를 요청하세요.
