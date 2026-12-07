# Git 협업 규칙

## 원칙

- 작업은 항상 이슈에서 시작하고, 코드·문서·작업 지침 변경은 모두 PR로만 `main`에 들어갑니다.
- `main`에서 직접 커밋·cherry-pick·merge하지 않습니다.
- `main`에는 직접 push할 수 없습니다. 관리자도 예외가 없습니다. (저장소 최초 커밋만 예외)
- PR을 `main`에 병합할 때는 GitHub의 Squash and merge를 사용합니다. 작업 브랜치에 최신 `main`을 반영할 때는 rebase합니다.
- 비밀값(`.env`, 키움 앱키/시크릿키, DB 비밀번호)은 절대 커밋하지 않습니다. `.env.example`만 커밋합니다.

## 이슈

- 제목: `<type>: <한글 요약>` (예: `feat: 주문 체결 API`)
- 크기: 기능 하나 = 이슈 하나 = PR 하나. 작게 쪼개지 않습니다. 화면·API·DB를 함께 바꾸는 기능도 이슈 하나로 다룹니다.
- 템플릿: 기능(`feat`), 버그(`fix`), 작업(`chore`, `docs`, `refactor`, `test`) 중 하나를 고릅니다. 템플릿 없는 빈 이슈는 만들 수 없습니다.
- 라벨: 기능은 `enhancement`, 버그는 `bug`, 문서는 `documentation`을 붙입니다.
- 본문의 완료 조건은 리뷰어가 확인할 수 있는 문장으로 씁니다.

### 메타데이터 자동 설정

- 이슈 생성 화면의 YAML 폼은 라벨·Issue Type·프로젝트를 지정합니다.
  기능은 `Feature`, 버그는 `Bug`, 문서·작업·리팩터링·테스트는 `Task`입니다.
- 제목의 `feat/fix/docs/chore/refactor/test:`에 맞는 `type:*` 라벨을 사용합니다.
  기능·버그·문서는 각각 기존 `enhancement`·`bug`·`documentation`도 적용합니다.
- `Issue and PR metadata` workflow는 이슈 생성·수정·재오픈 시 CLI/API 생성 건도 보완합니다.
  이미 지정한 Issue Type·마일스톤·사용자 라벨은 보존합니다.
- 기본 마일스톤은 열린 `최종발표`이며, 기본값은 `.github/metadata.json`에서 관리합니다.
  새 일정으로 바꾸면 설정도 함께 갱신하세요. 없는 마일스톤은 자동 생성하지 않고 오류를 표시합니다.
- 프로젝트 `Trade101 개발 일정`의 내장 Auto-add가 이 저장소의 열린 이슈·PR을 추가합니다.
  폼의 프로젝트 지정은 작성자 권한에 따라 제한되므로 이 Auto-add로 보완합니다.
- PR 본문에 같은 저장소의 이슈를 `Closes #번호`로 연결하거나 `Refs #번호`로 참조합니다.
  `Ref #번호`도 사용할 수 있으며 참조는 한 줄에 하나씩 적습니다. 해당 이슈의 라벨·마일스톤을 상속하고,
  PR 자체의 제목 유형은 `type:*` 라벨로 구분합니다. PR에는 네이티브 Issue Type이 없습니다.
  연결 이슈들이 서로 다른 마일스톤을 가지면 PR 마일스톤을 직접 선택해야 합니다.
- PR 본문을 수정하면 자동화가 다시 실행됩니다. 기존 PR 마일스톤은 덮어쓰지 않습니다.
- 이 workflow와 이슈 폼은 기본 브랜치에 머지된 뒤 적용됩니다. 별도의 프로젝트 토큰은 필요하지 않습니다.
  `pull_request_target`은 기본 브랜치 코드만 실행하며 PR 브랜치 코드는 실행하지 않습니다.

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
- PR로 작업이 완료되면 `Closes #이슈번호`를 적어 머지 시 이슈를 닫습니다. 후속 작업이 남으면 `Refs #이슈번호`를 씁니다.

### 커밋 본문

- 제목 아래 한 줄을 비우고 씁니다. 짧은 변경이면 생략해도 됩니다.
- 무엇을 바꿨는지보다 왜 바꿨는지를 씁니다.
- 브랜치 안의 커밋은 스쿼시되므로 작업 단위로 자유롭게 나눠도 됩니다. 다만 제목 형식은 지킵니다.

### 커밋 템플릿

저장소 루트의 `.gitmessage`를 커밋 템플릿으로 씁니다. 클론한 뒤 한 번 실행합니다.

```bash
git config commit.template .gitmessage
```

이후 `git commit`(`-m` 없이)을 실행하면 편집기에 형식 안내가 열립니다.

## 작업 흐름

1. 이슈를 만듭니다. (기능/버그 템플릿 사용)
2. `main`에서 브랜치를 만듭니다. 이름은 위 규칙을 따릅니다.
3. 작업 브랜치를 최신 `origin/main` 위로 rebase하고 검증한 뒤 push하여 PR을 만듭니다. 본문에 작업 완료 여부에 따라 `Closes #이슈번호` 또는 `Refs #이슈번호`를 넣습니다.
4. PR에서 `Enable auto-merge` → `Squash and merge`를 선택해 리뷰 후 자동 머지를 예약합니다.
   CLI에서는 `gh pr merge <PR번호> --auto --squash`를 사용합니다.
5. 상대방의 승인(Approve) 1건과 필수 CI 검사 `Backend`, `Frontend` 성공이 모두 충족되면 자동으로 Squash merge됩니다.
6. 머지된 브랜치는 자동으로 삭제됩니다.

## 리뷰 반영 시 주의

### Merge after review

- GitHub 기본 Auto-merge를 사용하며, PR마다 자동 머지를 활성화합니다.
- `main` 보호 규칙은 승인 1건과 GitHub Actions의 `Backend`, `Frontend` 성공을 요구합니다.
- PR 브랜치는 최신 `main`을 포함해야 합니다. 뒤처지면 아래 절차대로 rebase하고 CI와 리뷰를 다시 받습니다.
- 승인 전, CI 실패·실행 중, 최신 `main` 미반영 상태에서는 머지되지 않습니다. 관리자에게도 같은 조건이 적용됩니다.
- GitHub의 `Changes requested` 리뷰가 남아 있으면 이를 해소해야 합니다.
- 자동 머지 예약 취소: `gh pr merge <PR번호> --disable-auto`.

리뷰를 반영해 새 커밋을 push하면 기존 승인이 초기화됩니다.
수정 후 상대방에게 다시 승인을 요청하세요.

## main이 앞서 나갔을 때

작업 브랜치에서 최신 `main`을 가져와 그 위에 작업 커밋을 다시 쌓습니다. 이 과정에서 `main`을 작업 브랜치에 머지하지 않습니다.

```bash
git fetch origin main
git rebase origin/main
```

충돌이 나면 해결한 파일을 `git add`한 뒤 `git rebase --continue`를 실행합니다. 반영 후 `git log --oneline origin/main..HEAD`로 작업 커밋을 확인하고, 변경 범위의 테스트를 다시 실행합니다.

- 아직 공개하지 않은 작업 브랜치는 일반 `git push -u origin HEAD`로 올립니다.
- 이미 올린 개인 작업 브랜치는 원격에 동료 커밋이 없는지 확인한 뒤 push할 때 `--force-with-lease` 옵션을 사용합니다. 원격이 바뀌어 명령이 거부되면 새 커밋을 확인하고 반영합니다.
- 여러 사람이 함께 쓰는 브랜치는 작성자들과 먼저 이력 변경을 합의합니다. 합의 전에는 기존 원격 이력을 유지하고, 필요하면 rebase한 별도 브랜치를 올립니다.
- PR이 이미 열려 있다면 push 후 기존 승인이 초기화되므로 리뷰어에게 다시 리뷰를 요청하세요.
