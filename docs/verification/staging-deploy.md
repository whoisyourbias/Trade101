# 스테이징 배포 검증 (#89)

## 로컬 확인

2026-12-22, `main` `fc9a8f9` 기준. Docker 안에 가짜 서버를 두고 배포 스크립트를 실행했다. DB는 별도 MySQL 8.4 컨테이너, 비밀값은 가짜 Secrets Manager 응답, 인증서는 자체 서명을 사용했다. 외부 네트워크를 차단해 키움, AWS는 호출하지 않았다.

| 확인 항목 | 결과 |
|---|---|
| 첫 배포 | TLS로 DB에 접속해 마이그레이션 10개 적용, 약 11초 뒤 정상 |
| 화면과 API | HTTP는 HTTPS로 이동, 하위 경로 직접 접근 가능, `/api/health` 정상 |
| 실시간 스트림 | `/api/sse/public`이 버퍼링 없이 첫 이벤트 전달 |
| 로그인 요청 | 같은 출처의 POST는 앱까지 도달(없는 계정이라 401), 다른 출처는 403 |
| 프록시 신뢰 주소가 틀린 경우 | 같은 출처의 POST도 `Invalid CORS request` 403 |
| 비밀값 노출 | 컨테이너 설정, Docker 디스크 파일, 앱 로그에 없음 |
| 필수 비밀값 누락 | 항목 이름만 출력하고 중단, 실행 중인 앱 유지 |
| 비밀값 변경 후 `restart` | 앱 컨테이너 재생성 |
| 웹만 배포 | 앱 컨테이너 유지 |
| 기동하지 못하는 앱 배포 | 약 6초 뒤 직전 버전으로 복구, 실패 로그 보존 |
| 재부팅 | 비밀값 파일이 없어 앱이 멈춘 상태에서 `restart`로 복구 |
| 메모리 | 접속자가 없을 때 앱 약 360MB, Nginx 약 10MB |

## 실제 서버 확인

2026-12-22 장중, `main` `71ffa94`에 배포 파일을 더한 이미지로 AWS에 배포해 확인했다. 서버는 `t3.small`, DB는 RDS `db.t4g.micro`다.

| 확인 항목 | 결과 |
|---|---|
| 첫 배포 | 마이그레이션 10개 적용을 포함해 23초. 앱 기동은 약 18초 |
| 키움 조회 | 로컬과 같은 서비스 키로 인기 종목 시세 조회 성공, `8010`과 `8050` 오류 없음 |
| 키움 실시간 시세 | 25초 동안 체결 약 1,500건 수신, 공용 종목 19개 모두 갱신 |
| 로그인 요청 | 같은 출처의 POST는 앱까지 도달(없는 계정이라 401), 다른 출처는 403 |
| 출구 IP | 서버에서 나가는 IP가 Elastic IP와 일치 |
| DB 접근 | 앱 계정은 TLS로 접속, 외부에서 3306 접속은 차단 |
| HTTPS 인증서 | Let's Encrypt 발급과 갱신 시험 성공, 매일 확인하는 타이머 활성화 |
| 재부팅 | 43초 뒤 자동 복구, 키움 실시간 연결도 재개 |
| SES | 발신 도메인과 DKIM 인증 완료 |
| 메모리 | 접속자가 거의 없는 장중에 앱 약 390MB, 서버 전체 1.9GB 중 1.2GB 여유 |

## GitHub Actions 연결 확인 (2026-12-23)

- GitHub 환경은 `staging`이며 배포 허용 규칙은 브랜치 `main` 하나다. 저장소 변수 `STAGING_AUTO_DEPLOY=true`를 확인했다.
- 배포용 CloudFormation 스택이 생성됐다. cfn-lint, IAM 역할에 대한 Guard 규칙 7개와 서비스 템플릿 검사를 통과했다. Access Analyzer가 신뢰 정책의 단일 수신자 조건을 확인하도록 제안했다. `StringEquals`로 수신자를 하나만 지정했다. 오류와 보안 경고는 없었다.
- 로컬 테스트 11개가 통과했다. CI 실패, 검사 누락, 다른 실행 ID, 오래된 자동 배포 거절, 수동 재배포 선택과 배포 파일 복원을 포함한다.
- 실제 병합 후 실행 기록은 [CI](https://github.com/whoisyourbias/Trade101/actions/workflows/ci.yml)와 [Deploy staging](https://github.com/whoisyourbias/Trade101/actions/workflows/deploy-staging.yml)에서 같은 커밋으로 비교한다. Actions 요약의 해시와 서버의 `revision`, `current`를 대조한다.

## 확인하지 못한 것

- 가입 메일 수신, 회원 키 등록, 모의 주문은 실제 계정으로 확인하지 않았다.
- 로컬 앱과 스테이징을 같은 키로 동시에 켠 상태, 로컬에서 받은 토큰이 남아 있는 상태는 시험하지 않았다.
- 여러 명이 동시에 접속할 때의 메모리는 측정하지 않았다.

## 다시 확인하기

```bash
python3 -m unittest discover -s deploy/staging/tests
docker build -f backend/Dockerfile .
docker build -f frontend/Dockerfile .
```
