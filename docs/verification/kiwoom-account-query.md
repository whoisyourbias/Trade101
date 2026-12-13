# 잔고·예수금 조회 검증

확인일: 2026-12-13 · 이슈 #28

## 구현 범위

- `GET /api/me/account/deposit`: `kt00001`, 일반조회 `qry_tp=2`.
- `GET /api/me/account/balance?cursor=...`: `kt00018`, KRX·합산, 요청별 한 페이지 조회.
- 인증된 회원의 자격증명을 선택한다. 키움 `next-key` 원문을 전달하며 서버 커서 저장소·서명·자체 만료 정책은 없다.
- 기존 `KiwoomPage`의 JSON 응답을 어댑터에서 엄격하게 검사한다. 문자열·목록 자료형을 자동 보정하지 않고 금액은 `BigDecimal`, 수량은 `Long`으로 변환한다.

## 자동 검증

계좌 조회 전용 테스트 29건에서 아래 항목을 확인했다.

- 일반조회 본문, API ID·경로·회원 Bearer 토큰, 회원별 토큰 격리와 미연결 시 외부 호출 없음.
- 예수금·주문가능금액 구분, 부호·소수·앞자리 0·누락 유지, 잘못된 자료형과 숫자 표현 거절.
- 잔고 종목코드·현재가·수량·수익률 변환, 잘못된 목록·종목코드·소수 및 범위 초과 수량 거절.
- 첫 페이지·마지막 페이지의 다음 키 전달, 후속 페이지 KRX·합산 유지, 누락 요약의 합산·대체 없음, 초당 1회 호출 제한.
- 후속 페이지 표시와 다음 키 누락의 불일치, 키움 인증·IP·호출 한도·기타 오류 매핑.
- 로그인 필요, GET의 CSRF 토큰 불필요, `no-store`, nullable 응답 필드, URL로 전송한 커서 원문 유지.
- 조회 전후 세션 검사, 고정 Clock 기반 조회 완료 시각, 빈 커서·길이 초과·제어문자 입력 사전 거절.

실행 명령: 백엔드 디렉터리에서 Java 17로 `./gradlew test --offline --rerun-tasks`.

최종 전체 결과: 473건, 실패 0건, 오류 0건, 건너뜀 1건. 계좌 조회 전용 29건은 모두 통과했다.

## 실제 모의투자 미검증 항목

이번 작업에서는 실제 키움 서버에 요청하지 않았다. 로컬 HTTP 스텁 성공을 실제 모의투자 검증으로 간주하지 않는다.

- 일반조회에서 선정 예수금 필드의 실제 반환 여부.
- 잔고의 실제 페이지 분할, 중간 페이지 및 후속 페이지 계좌 요약 반환 방식.
- 키움 커서 유효기간·페이지 사이 스냅샷 일관성·다른 회원이나 조건의 키를 전달했을 때의 동작은 원본 명세에 없음.

실제 계좌 데이터·앱키·시크릿키·토큰·커서 원문은 이 문서에 기록하지 않는다.

## 운영 진단 로그

잔고(`apiId=kt00018`)·예수금(`apiId=kt00001`) 조회 실패는 WARN(비즈니스 오류) 또는 ERROR(예상하지 못한 런타임 오류)로 기록한다. `memberId`, `apiId`, `continuation`(후속 페이지 여부), `stage`, `errorCode`, `elapsedMs`로 회원·조회 종류와 실패 단계를 확인한다. 정상 완료는 DEBUG다.

| `stage` | 확인 지점 |
|---|---|
| `CREDENTIAL_LOOKUP` | 회원 연결 조회·복호화·서비스 앱키와의 충돌 검사 |
| `KIWOOM_REQUEST` | 연결 유효성 검사, 토큰 획득, 호출 제한 대기, 키움 요청·응답 수신 |
| `RESPONSE_MAPPING` | 계좌 응답을 서비스 데이터로 변환 |
| `CONNECTION_CHECK` | 반환 직전 회원 연결 버전 재검사 |

자격증명 공급자의 거부 로그는 `reason`으로 원인을 구분한다.

| `reason` | 의미 |
|---|---|
| `MEMBER_ID_MISSING` | 회원 ID가 전달되지 않음 |
| `MEMBER_NOT_FOUND` | 회원의 연결 버전을 조회할 수 없음 |
| `CONNECTION_NOT_FOUND` | 등록된 키움 연결이 없음 |
| `SERVICE_APP_KEY_CONFLICT` | 등록된 회원 앱키가 서비스 앱키와 같아 사용을 거부함 |
| `CONNECTION_CHANGED` | 사용 중인 자격증명의 연결 버전이 더 이상 유효하지 않음. `connectionVersion`은 사용하던 버전 |

예를 들어 `reason=SERVICE_APP_KEY_CONFLICT`와 `stage=CREDENTIAL_LOOKUP errorCode=KIWOOM_CONNECTION_REQUIRED`가 함께 나오면 키움 잔고 TR 호출 전 서버의 자격증명 선택 단계에서 거부된 것이다. 등록 시 충돌 검사를 우회해도 조회 시 충돌 검사는 별도로 적용된다.

추가한 로그에는 앱키·시크릿키·토큰·계좌번호·잔고 금액·커서 원문·외부 응답·예외 메시지나 원인을 기록하지 않는다. `KiwoomConnectionLoggingTest`에서 거부 사유, 실패 단계, 원본 예외 유지와 키·커서·예외 상세 비노출을 검증한다. 실제 Swagger 호출의 원인은 재현 로그로 확인해야 한다.

로그 추가 검증(Java 17, `./gradlew test --offline`):

- 관련 테스트 35건(신규 진단 로그 테스트 9건 포함) 통과.
- 현재 작업트리 전체 491건: 실패 1건, 오류 0건, 건너뜀 1건. 기존 미커밋 변경인 `EncryptedMemberCredentialProtection.conflictsWithService()`의 무조건 `false` 반환으로 `MemberSignupIntegrationTest`의 서비스 앱키 등록 거부 검증(409 기대)이 실패했다.
- 기존 미커밋 변경만 제외한 별도 검증용 복사본에서 전체 491건: 실패 0건, 오류 0건, 건너뜀 1건. 원래 작업트리의 사용자 수정은 보존했다.

## 프로파일별 자격증명 분리 검증

확인일: 2026-12-13 · 이슈 #28. 기존 임시 `conflictsWithService() = false` 변경은 프로파일별 정책 빈으로 대체했다.

- `local`은 `LocalKiwoomCredentialProvider` / `LocalMemberKiwoomCredentialPolicy`, `test`·`prod`·기본 비로컬 컨텍스트는 `MemberKiwoomCredentialProvider` / `DefaultMemberKiwoomCredentialPolicy`를 각각 하나씩 등록한다.
- 서로 다른 실제 회원이 키 등록 없이 서비스 키를 받되 회원별 범위·연결 버전은 유지한다. 연결 버전 변경·회원 삭제 시 기존 자격증명을 거부한다.
- 비로컬 환경은 암호화한 DB 회원 키를 읽고 서비스 앱키와의 충돌을 거부한다. 회원 간 키 중복 등록의 통합 테스트도 통과했다.
- 로컬 공급자로 예수금·잔고의 HTTP 스텁을 호출해 서비스 키 기반 인증과 응답 변환을 확인했다.
- 공용 실시간 설정을 비운 로컬 정책에서 동일 키로 회원 WebSocket LOGIN·계좌 구독·이벤트 전달을 확인했다. 기존 비로컬 동일 키 거부 검증은 유지했다.

실행: Java 17로 `./gradlew test --offline`. 현재 작업트리 전체 502건, 실패 0건, 오류 0건, 건너뜀 1건. 실제 키움 서버·Swagger를 통한 모의투자 호출은 이번 자동 검증에 포함하지 않았다.
