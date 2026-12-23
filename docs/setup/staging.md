# 스테이징 운영 가이드

구성과 결정 이유는 [스테이징 1단계 배포 설계](../design/2026-12-22-staging-deploy-design.md)를 참고한다.

> 이 저장소는 공개이므로 GitHub Actions 로그도 누구나 볼 수 있다. 배포 스크립트와 워크플로에서 앱 로그나 비밀값을 출력하지 않는다.

## 배포

저장소 변수 `STAGING_AUTO_DEPLOY=true`로 운영한다. `main`에 push하면 `CI`가 실행된다. 같은 실행에서 `Backend`와 `Frontend`가 모두 성공해야 [Deploy staging](https://github.com/whoisyourbias/Trade101/actions/workflows/deploy-staging.yml)이 해당 커밋을 배포한다. PR과 수동 CI 실행은 배포를 시작하지 않는다.

1. 배포를 한 번에 하나씩 실행한다. 자동 배포 도중 `main`이 앞서가면 서버 전환 전에 다시 검사해 오래된 커밋을 거절한다.
2. `backend/`와 `frontend/`의 Git 트리 해시 앞 16자를 각각 앱과 웹 이미지 태그로 쓴다. ECR에 없는 이미지만 빌드한다.
3. SSM이 서버에서 `main` 이력과 SHA를 확인하고 같은 방식으로 태그를 계산한다. 복사해 둔 최초 배포 파일은 그대로 보관하고, 새 파일로 Docker Compose를 실행한다.
4. 서버가 180초 안에 정상 상태가 되지 않거나 서버 내부에서 HTTPS로 `/api/health` 호출에 실패하면 직전 이미지로 복구를 시도하고 이전 배포 파일을 복원한다. 이후 Actions의 외부 HTTPS 검사는 홈페이지와 API의 `UP` 응답을 확인한다. 외부 검사만 실패하면 워크플로에 실패로 표시되며 자동으로 이미지를 바꾸지 않는다.

**중지와 재배포**  시연 중에는 `STAGING_AUTO_DEPLOY=false`로 새 자동 배포를 막을 수 있다. 실행 중인 배포는 취소되지 않는다. 단일 서버라 앱 교체 때 로그인과 실시간 시세 연결이 끊긴다. EC2와 DB는 미리 켜 둔다. 서버가 꺼져 있던 동안 놓친 배포는 기동 후 수동으로 실행한다.

**수동 복구**  Actions의 `Deploy staging → Run workflow`에서 브랜치를 `main`으로 선택한다. `sha`를 비우면 최신 `main`을, 이전에 성공한 전체 SHA를 입력하면 해당 버전을 배포한다. 자동 배포 도입 이후의 커밋이며 해당 SHA의 `main` push CI 기록이 남아 있어야 한다. 이전 버전과 호환되는 DB 변경인지 먼저 확인한다. DB 스키마는 자동 복구되지 않는다.

## 서버에서 확인

```bash
docker ps                                    # 실행 상태
docker logs --tail 200 trade101-staging-app-1
cat /opt/trade101/revision                   # 마지막으로 서버에 적용된 Git SHA
cat /opt/trade101/current                    # 배포된 앱, 웹 버전
cat /opt/trade101/last-deploy.log            # 마지막 배포 기록. 실패했다면 컨테이너 로그 포함
/opt/trade101/repo/deploy/staging/deploy.sh restart
```

재부팅하면 `/run`의 비밀값이 사라진다. `trade101.service`가 부팅할 때 `deploy.sh restart`를 실행해 다시 받는다.

## 비밀값

Secrets Manager의 비밀 하나에 아래 이름으로 저장한다. 값을 바꾼 뒤 `deploy.sh restart`를 실행해야 반영된다.

| 이름 | 필수 | 설명 |
|---|---|---|
| `DB_HOST`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD` | 예 | RDS 주소와 앱 전용 계정. 자동 교체되는 관리자 비밀번호는 쓰지 않는다 |
| `KIWOOM_APP_KEY`, `KIWOOM_SECRET_KEY` | 예 | 로컬과 같은 서비스 키. [함께 쓸 때 주의할 점](#키움-서비스-키를-로컬과-함께-쓸-때)을 확인한다 |
| `TRADE101_MEMBER_ENCRYPTION_KEY` | 예 | `openssl rand -base64 32`로 생성한다. 잃어버리면 회원이 등록한 키를 복구할 수 없으므로 따로 백업한다 |
| `TRADE101_MEMBER_FINGERPRINT_KEY` | 예 | 위와 같은 방법으로 별도 값을 생성하고 백업한다 |
| `GMS_BASE_URL`, `GMS_API_KEY` | 아니요 | AI 텍스트 생성을 쓸 때 넣는다 |
| `DB_PORT`, `TRADE101_MEMBER_ENCRYPTION_KEY_ID`, `TRADE101_MEMBER_PREVIOUS_ENCRYPTION_KEYS` | 아니요 | 기본값이 아닐 때 넣는다 |

배포 스크립트는 필수값 누락, 잘못 적은 이름, 32바이트가 아닌 암호화 키를 찾으면 실행 중인 앱을 건드리지 않고 중단한다.

앱 전용 DB 계정은 RDS 관리자 계정으로 한 번 만든다.

```sql
CREATE DATABASE trade101 CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'trade101_app'@'%' IDENTIFIED BY '<비밀번호>' REQUIRE SSL;
GRANT ALL PRIVILEGES ON trade101.* TO 'trade101_app'@'%';
```

## 키움 서비스 키를 로컬과 함께 쓸 때

같은 키로 접속한 서버가 둘이면 나중에 붙은 쪽이 먼저 붙은 쪽의 실시간 연결을 끊는다. 끊긴 쪽은 약 1초 안에 다시 접속하므로, 스테이징과 로컬을 함께 켜 두면 양쪽의 실시간 시세가 계속 끊겼다 붙는다.

스테이징으로 시연하거나 실시간 시세를 확인하는 동안에는 같은 키를 쓰는 로컬 앱을 모두 끈다. 로컬 앱을 켜 둬야 하면 로컬 `.env`를 아래처럼 바꾸고 다시 시작한다. 로컬의 실시간 시세는 나오지 않고 나머지 조회는 그대로 동작한다.

```bash
KIWOOM_WEBSOCKET_URL=wss://localhost:9/disabled
```

- 키움에 등록하는 허용 IP에는 로컬과 스테이징의 IP가 모두 있어야 한다.
- 키움은 토큰을 받은 IP와 호출한 IP가 다르면 `8010`으로 거절한다. 같은 키로는 같은 토큰이 다시 나오는 것을 관찰했으므로, 로컬에서 받은 토큰이 남아 있으면 스테이징 호출이 거절될 수 있다.
- 키움 호출 한도도 함께 쓴다. 두 서버가 동시에 조회하면 한도 초과 오류가 날 수 있다.
- 회원이 서비스 키와 같은 키를 등록하면 그 회원의 개인 실시간 연결은 열리지 않는다. 시연 계정에는 서비스 키와 다른 모의투자 키를 등록한다.

## AWS 구성

서버, 고정 IP, RDS, ECR, 비밀 보관함, SES 도메인은 `deploy/staging/infra.yml` 스택 하나로 관리한다. 바꿀 때는 콘솔에서 직접 고치지 않고 이 파일을 수정한 뒤 변경 세트로 확인하고 적용한다.

```bash
aws cloudformation create-change-set --stack-name trade101-staging --change-set-name <이름> \
  --template-body file://deploy/staging/infra.yml --capabilities CAPABILITY_IAM \
  --parameters ParameterKey=HostName,UsePreviousValue=true ParameterKey=VpcId,UsePreviousValue=true \
    ParameterKey=AppSubnetId,UsePreviousValue=true ParameterKey=DbSubnetIds,UsePreviousValue=true
```

- 메모리가 부족하면 `InstanceType`을 `c7i-flex.large`로 바꾼다. 서버가 재시작되지만 고정 IP는 유지된다.
- 백업은 1일만 보관한다. AWS 무료 플랜이 7일을 거절한다.
- 스택을 지우면 RDS는 마지막 스냅샷을, Secrets Manager는 비밀값을 남긴다. RDS는 삭제 방지를 먼저 꺼야 지워진다.

### 서버를 새로 만들었을 때

1. 저장소의 `deploy/staging`을 `/opt/trade101/repo/deploy/staging`에 두고, `server.env.example`을 채워 `/opt/trade101/server.env`에 둔다.
2. DNS가 고정 IP를 가리키면 `certificate.sh`를 실행해 HTTPS 인증서를 발급받는다. 인증서가 없으면 웹 컨테이너가 시작되지 않는다.
3. `deploy.sh <앱 버전> <웹 버전>`으로 배포한다.
4. `trade101.service`, `trade101-certificate.service`, `trade101-certificate.timer`를 `/etc/systemd/system/`에 복사하고 `trade101.service`와 `trade101-certificate.timer`를 활성화한다. 타이머가 인증서를 매일 확인하고 만료가 가까우면 갱신한다.

### DNS

Cloudflare에 아래 레코드를 모두 `DNS only`로 등록한다. 값은 스택 출력에 있다.

- 접속 주소의 A 레코드: `PublicIp`
- SES 발신 인증 CNAME 세 개: `DkimName1`~`3` → `DkimValue1`~`3`

## GitHub 설정

배포 권한은 서버와 DB를 관리하는 스택과 별개로 `deploy/staging/github-actions.yml`로 관리한다. 스택 이름 `trade101-staging-deploy`가 SSM 문서 이름이다. 기존 `trade101-staging` 스택의 `InstanceId` 출력을 매개변수로 사용한다. 서버가 교체되면 이 매개변수와 GitHub 환경 시크릿을 함께 갱신한다.

- AWS 계정에 GitHub OIDC 제공자가 하나만 있어야 한다. 다른 스택이 이미 관리하는 계정에서는 해당 제공자를 참조하도록 조정한다.
- 신뢰 정책은 GitHub가 발급하는 저장소 고유 ID 포함 `sub`, `staging` 환경, `refs/heads/main`, 워크플로 이름 `Deploy staging`과 STS 수신자를 검사한다. 저장소 이전이나 이름 변경 때 `gh api repos/whoisyourbias/Trade101/actions/oidc/customization/sub`의 접두사를 확인한다.
- Actions는 ECR 두 저장소에 이미지 업로드, 지정 서버에 전용 배포 명령 전송, 서울 리전에서 명령 결과 조회와 ECR 인증만 할 수 있다. 앱 비밀값은 서버 역할로만 읽는다.
- 서버에 기존 `/opt/trade101/repo/deploy/staging` 디렉터리가 필요하다. 첫 자동 배포 때 별도 `/opt/trade101/source`를 만들고 공개 저장소에서 배포 파일을 가져온다. SSM 명령의 환경 변수 전달을 지원하는 에이전트가 필요하다.

`staging` 환경의 배포 규칙에는 브랜치 `main`만 추가한다. 같은 이름의 태그는 허용하지 않는다.

| 종류 | 이름 | 값 |
|---|---|---|
| 환경 시크릿 | `AWS_DEPLOY_ROLE_ARN` | 배포 스택의 `DeployRoleArn` 출력 |
| 환경 시크릿 | `AWS_INSTANCE_ID` | EC2 인스턴스 ID |
| 환경 변수 | `STAGING_URL` | `https://<호스트>` |
| 저장소 변수 | `STAGING_AUTO_DEPLOY` | 자동 배포를 켤 때만 `true` |
