# 검증 스크립트

모든 명령은 저장소 루트에서 실행한다. 키움 도구는 Python 3.9 이상과 표준 라이브러리만 사용하며,
`Asia/Seoul` 시간대 데이터가 필요하다.

| 파일 | 용도 | 기본 실행 |
|---|---|---|
| `kiwoom-order-probe.py` | 요청 필드를 직접 지정해 케이스별 최초 주문 응답 수집 | 네트워크 없는 요청 미리보기 |
| `kiwoom-order-verify.py` | 실제 검증에 사용한 인증·종목·잔고 사전 조회 및 주문가능수량 2배 매수 절차 | 서버 조회와 요청 계획 기록. 주문은 미전송 |
| `check-popular-stock-paths.py` | 인기 종목 경로의 로컬 Vite·Spring·HTTPS 스텁 검증 | 기존 로컬 통합 검증 도구 |
| [tutor-curation/](../docs/verification/tutor-curation/README.md) | AI 튜터 문항 평가 수집과 대시보드 생성 | `python3 scripts/tutor-curation/compile.py --check`로 저장 기록 검증 |
| `gms-responses-probe.py` | GMS Responses API의 `instructions`·`text.format`(JSON 스키마) 지원 관찰 | 네트워크 없는 요청 미리보기 |
| `tests/` | 키움 주문 도구와 GMS 관찰 도구의 외부 네트워크 없는 자동 테스트 | 실제 키·계좌 불필요 |

## 인증정보와 기록

`kiwoom-order-verify.py`는 **스크립트가 속한 저장소 루트의 `.env`**를 기본으로 읽는다.
다른 작업트리의 키를 자동 탐색하지 않는다. `--env-file <경로>`로 파일을 명시할 수도 있다.
파일을 읽을 때는 해당 파일의 키만 사용하며 환경변수의 다른 계좌 키와 섞지 않는다.
기본 `.env`가 없고 `--env-file`도 지정하지 않으면 환경변수의
`KIWOOM_APP_KEY`, `KIWOOM_SECRET_KEY`를 사용한다.

수동 수집기 `kiwoom-order-probe.py`는 기존 방식대로 환경변수만 받는다.
두 도구 모두 URL은 `https://mockapi.kiwoom.com`으로 고정되어 있다.
공용 실행기는 `KIWOOM_BASE_URL`이 설정돼 있으면 모의투자 주소인지 검사하고, 다른 주소면 중단한다.
`.env`는 셸로 실행하지 않으며 변수 치환·명령 치환·여러 줄 값은 지원하지 않는다.

기본 기록은 Git에서 제외한 `.local/kiwoom-order-probe/`에 생성한다.
`--output`으로 기존에 없는 JSONL 파일을 지정할 수 있으며 기존 파일은 덮어쓰지 않는다.
파일 권한은 `0600`이다. 사용자 지정 경로의 결과도 커밋하지 않는다.
키·토큰·인증 헤더는 기록하지 않고 알려진 비밀값이 응답 문자열에 반사되면 마스킹한다.
환경 프록시·HTTP 리다이렉트를 사용하지 않는다.

## 사전 조회와 오류 케이스

다음은 가격 누락·가격 0·미보유 매도 검증의 사전 조회다.
**실제 서버에서 인증·조회 요청이 발생하지만 주문은 하지 않는다.**

```sh
python3 scripts/kiwoom-order-verify.py \
  --mode cases --env-file .env --stock 005930 \
  --case price-missing --case price-zero --case unheld-sell \
  --conditions '실행 당시 장 상태와 계좌 확인 조건'
```

실제 주문은 같은 명령에 `--execute`를 추가할 때만 전송한다.
수집 대상은 `--case`로 명시적으로 선택하며 중복 선택은 금지한다.

선택 가능 케이스:
`invalid-stock`, `qty-zero`, `qty-negative`, `qty-fractional`,
`price-missing`, `price-zero`, `price-negative`, `price-fractional`,
`price-text`, `unheld-sell`, `outside-hours`.

- 현재가의 절댓값을 기준 지정가로 정하고, 조회된 상·하한가 범위 안인지 확인한다.
- 수량·가격 오류는 기준 요청의 해당 필드를 바꿔 관찰한다. 정상 매수·매도는 이 실행기에서 제외한다.
- `invalid-stock`에는 `--invalid-stock <종목코드>`가 필요하다. 해당 종목의 이름이 조회되면 중단한다.
- `unheld-sell`은 `--stock` 종목을 1주 매도한다. KRX 합산 잔고의 마지막 페이지까지 확인 가능한 경우만
  진행하며, 후속 페이지가 있거나 종목 보유 여부가 불분명하면 중단한다. 모든 보유 종목 목록은 기록하지 않는다.
- `outside-hours`는 장외 시간에 직접 실행한다. 거래일·시간대 판정이나 자동 대기는 하지 않는다.

직접 준비한 요청을 네트워크 없이 확인하려면 수동 수집기를 사용한다.

```sh
python3 scripts/kiwoom-order-probe.py \
  --case qty-zero --stock 005930 --price 169800 \
  --conditions '요청 미리보기, 서버 호출 없음'
```

위 예시 가격은 현재 가격을 보장하지 않는다. 수동 수집기의 전체 옵션은 `--help`로 확인한다.

## 주문가능수량 2배 초과 매수

조회만 수행하려면 다음 명령을 사용한다.

```sh
python3 scripts/kiwoom-order-verify.py \
  --mode excess --env-file .env --stock 005930
```

실제 초과 주문 한 건을 전송하려면 `--execute`를 추가한다.
실행할 때마다 가격과 수량을 새로 조회하며, 이전 조회 결과를 읽어 주문하지 않는다.

1. 현재가의 절댓값을 기준 지정가로 정하고 조회된 가격 범위를 확인한다.
2. 같은 종목·가격으로 `kt00011`을 조회한다.
3. `aplc_rt`에 대응하는 `profa_<증거금률>ord_alowq`를 선택하고 **정확히 2배**를 요청수량으로 계산한다.
   계좌증거금률이나 `min_ord_alowq`로 임의 대체하지 않는다.
4. 적용률·수량이 없거나 0·잘못된 값이면 중단한다. 수량 필드 길이를 초과해도 주문하지 않는다.
5. 계산과 요청 계획을 기록한 후 KRX 지정가 매수 `kt10000`을 한 번만 요청한다.

이 모드는 주문 총액 상한이 없다. 큰 명목 금액을 요청할 수 있고, 거절을 예상해도 미접수를 보장하지 않는다.

초과 주문 전에는 `.local/kiwoom-order-probe/excess-buy.attempted`를 배타적으로 생성한다.
이미 있으면 재전송하지 않으며 성공·거절·통신 실패와 관계없이 자동 삭제하지 않는다.
`--attempt-file <경로>`로 변경할 수 있다. 재검증 전 기존 기록과 계좌 주문 내역을 확인하고
명시적으로 새 경로를 선택하거나 기존 파일을 정리한다. 조회만 할 때는 시도 파일을 만들지 않는다.

## 응답과 중단

공용 실행기는 허용한 사전 조회 필드와 계산·요청 계획을 기록한다.
주문은 수동 수집기의 공통 함수를 재사용하여 `before_send`, `response` 두 줄로 남긴다.
HTTP 상태, `return_code`, `return_msg`, `ord_no`, 시각·요청·조건을 보존한다.

- 인증·조회·주문 모두 자동 재시도하지 않는다. 요청 사이에는 1.1초 간격을 둔다.
- 주문번호가 비어 있지 않으면 HTTP 상태·코드와 관계없이 후속 요청을 중단한다. 자동 취소하지 않는다.
- 통신·응답 해석 실패나 성공 코드인데 주문번호가 없는 경우도 중단한다.
- 응답의 `null`, 비영 코드, HTTP 오류만으로 모든 상황의 미접수를 보장하지 않는다.
- 공용 실행기의 종료 코드: `0` 조회·선택 실행 완료, `1` 사전 조회·설정·파일 처리 실패,
  `2` 주문 응답에 따른 중단 또는 CLI 입력 오류, `130` 사용자 인터럽트.

## GMS 응답 형식 관찰

[GMS 구조화 응답 확장 설계](../docs/design/2026-12-22-gms-structured-response-design.md#검증)의 실연동 확인용이다.
표준 라이브러리만 쓰며 `GMS_API_KEY`, `GMS_BASE_URL`, `GMS_MODEL`(기본 `gpt-6-luna`)을 환경 변수나 `--env-file`로 받는다.
접속 주소는 저장소에 기록하지 않는다.

```sh
python3 scripts/gms-responses-probe.py                     # 요청 본문 미리보기, 네트워크 없음
python3 scripts/gms-responses-probe.py --execute           # basic·instructions·json-schema 3건 전송
python3 scripts/gms-responses-probe.py --execute --case json-schema
```

- 케이스: `basic`(`input`만), `instructions`(지시문 추가), `json-schema`(지시문 + `text.format` 엄격 스키마)
- 비민감 고정 문장만 보낸다. 실행할 때마다 케이스당 1건이 팀 크레딧을 쓴다. 재시도하지 않는다.
- 결과는 표준 출력에 케이스별 JSON 한 줄로 낸다. HTTP 상태, 응답 `status`, 응답에 반영된 지시문·형식, 사용량, 출력 텍스트,
  `json-schema`의 JSON 해석 여부가 담긴다. 오류이면 오류의 `type`·`code`·`param`·`message`만 낸다. 키는 출력하지 않는다.
- 프록시와 HTTP 리다이렉트를 쓰지 않는다.

## 자동 검증

```sh
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s scripts/tests -v
```

실제 서버로 요청하지 않고 키움 도구의 입력·케이스 본문, 사전 조회 실패 시 미전송,
적용 증거금률 선택·2배 계산, 1회 전송·중복 시도 차단, 미보유 확인,
주문번호 반환 시 중단, 기록 파일 보호와 비밀값 제외를 확인한다.

키움 필드·경로의 근거는 [명세 탐색 가이드](../docs/api/kiwoom/README.md)를 따라
원본의 `au10001`, `ka10001`, `kt00018`, `kt00011`, `kt10000`, `kt10001`을 확인한다.
호출 간격은 [국내 모의투자 호출 정책](../docs/design/2026-12-03-kiwoom-infra-design.md#국내-모의투자-호출-정책)을 따른다.
