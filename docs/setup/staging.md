# 스테이징 운영 가이드

구성과 결정 이유는 [스테이징 1단계 배포 설계](../design/2026-12-22-staging-deploy-design.md)를 참고한다.

> 이 저장소는 공개이므로 GitHub Actions 로그도 누구나 볼 수 있다. 배포 스크립트와 워크플로에서 앱 로그나 비밀값을 출력하지 않는다.

## 배포

GitHub Actions의 `Deploy staging`을 수동으로 실행한다. `sha`를 비우면 최신 `main`을 배포한다. `Backend`, `Frontend` 검사를 통과한 `main` 커밋만 배포할 수 있다.

`main`에 머지될 때마다 자동으로 배포하려면 저장소 변수 `STAGING_AUTO_DEPLOY`를 `true`로 둔다.

앱이 180초 안에 정상 상태가 되지 않거나 HTTPS 주소에서 `/api/health`가 응답하지 않으면 직전 버전으로 자동으로 되돌리고 워크플로가 실패한다.

이전 버전으로 되돌리려면 해당 커밋의 전체 SHA를 넣어 다시 실행한다. 배포 파일이 추가된 이후의 커밋만 지정할 수 있다.

## 서버에서 확인

```bash
docker ps                                    # 실행 상태
docker logs --tail 200 trade101-staging-app-1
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

`staging` 환경을 만들고 배포 브랜치를 `main`으로 제한한다.

| 종류 | 이름 | 값 |
|---|---|---|
| 환경 시크릿 | `AWS_DEPLOY_ROLE_ARN` | GitHub OIDC로 맡을 배포 역할. ECR 업로드와 이 서버에 대한 SSM 명령 실행만 허용한다 |
| 환경 시크릿 | `AWS_INSTANCE_ID` | EC2 인스턴스 ID |
| 환경 변수 | `STAGING_URL` | `https://<호스트>` |
| 저장소 변수 | `STAGING_AUTO_DEPLOY` | 자동 배포를 켤 때만 `true` |
