# 스테이징 배포 파일 로컬 검증 (#89)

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

## 확인하지 못한 것

- GitHub Actions 배포 워크플로는 문법만 검사했다. OIDC, ECR, SSM은 AWS 리소스를 만든 뒤 확인한다.
- `trade101.service`는 가짜 서버에 systemd가 없어 실행하지 못했다. 실행할 명령만 확인했다.
- ARM 이미지로 확인했다. 서버에서 쓸 x86 이미지는 GitHub Actions에서 처음 빌드된다.
- 실제 키움 시세 수신과 동시 접속 중의 메모리는 배포 후 다시 측정한다.

## 다시 확인하기

```bash
python3 -m unittest discover -s deploy/staging/tests
docker build -f backend/Dockerfile .
docker build -f frontend/Dockerfile .
```
