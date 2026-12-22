# 기본 용어·주문·결제·차트 튜토리얼 콘텐츠 설계 (#166)

[#150 학습 목표](https://github.com/whoisyourbias/Trade101/issues/150) · [#166 작업 범위](https://github.com/whoisyourbias/Trade101/issues/166) · [시나리오 합의](https://github.com/whoisyourbias/Trade101/pull/169#discussion_r4997444284) · [구현·검증 계획](../plans/2026-12-22-tutorial-content-plan.md)

회원은 앞 수업을 마치지 않아도 원하는 수업을 선택할 수 있다. 실습에서 직접 주문하거나 자료를 읽고 판단한 뒤, 완료 퀴즈에서 다른 사례로 같은 개념을 다시 확인한다. 수업을 다시 시작할 때마다 해당 시나리오의 초기 현금과 시세에서 출발한다.

## 수업 구성

[운영 수업](../../backend/src/main/resources/tutor/tutorials/) 18개 중 아래 14개가 #166 범위다. [#173](https://github.com/whoisyourbias/Trade101/issues/173)은 계좌와 포트폴리오 읽기 4개를 맡는다. 1-1·2-1·2-4·3-1은 주문과 답변을 함께 진행한다. 나머지 10개는 주문이나 관망 없이 답변만으로 끝난다.

**실습**은 주문 수와 답변 수를 순서대로 적었다. **퀴즈**는 통과에 필요한 점수와 전체 문항 수다. 평가 개념은 [등록된 개념 ID](../../backend/src/main/resources/tutor/concepts.json)를 사용한다.

| 수업 | 회원이 판단할 내용 | 실습 (주문 + 답변) | 퀴즈 | 평가 개념 |
|---|---|---:|---:|---|
| [1-1 생애 첫 주식 거래](../../backend/src/main/resources/tutor/tutorials/tutorial-1-1.json) | 한 주 가격과 주문 총액을 구별하고 목표 보유량에 맞춰 거래한 뒤 잔고를 읽는다. | 2 + 5 | 4/5 | `stock-price`, `quantity`, `buy-and-sell`, `cash-and-holding-change` |
| [1-2 오늘 주가가 5% 올랐다는 의미](../../backend/src/main/resources/tutor/tutorials/tutorial-1-2.json) | 매입가가 다른 두 사람의 시세 등락률이 같은 이유를 찾는다. | 0 + 2 | 2/2 | `stock-price`, `price-change-rate` |
| [2-1 원하는 가격에 살까, 지금 바로 살까?](../../backend/src/main/resources/tutor/tutorials/tutorial-2-1.json) | 반대편 호가를 읽고 주문 방식과 지정가 범위에서 체결 가능한 수량을 고른다. | 1 + 4 | 2/2 | `quote`, `order-type` |
| [2-2 주문했는데 주식이 안 보여요](../../backend/src/main/resources/tutor/tutorials/tutorial-2-2.json) | 접수·부분체결·미체결 내역을 보고 잔고에 반영된 수량을 구별한다. | 0 + 3 | 1/1 | `order-execution` |
| [2-3 잘못 넣은 주문은 어떻게 할까?](../../backend/src/main/resources/tutor/tutorials/tutorial-2-3.json) | 체결된 수량과 정정·취소 가능한 잔량을 나눈다. | 0 + 2 | 1/1 | `order-amend-cancel` |
| [2-4 10주 있는데 왜 5주를 못 팔까?](../../backend/src/main/resources/tutor/tutorials/tutorial-2-4.json) | 기존 매도 대기로 예약된 수량을 찾아 추가 매도 가능 수량을 판단한다. | 3 + 3 | 1/1 | `order-execution` |
| [2-5 주문가격을 잘못 입력했어요](../../backend/src/main/resources/tutor/tutorials/tutorial-2-5.json) | 전송 전 입력 오류, 접속매매 체결 근거, 체결 후 취소 가능 수량을 차례로 찾는다. | 0 + 3 | 2/3 | `order-type`, `order-amend-cancel` |
| [3-1 돈은 있는데 왜 주문이 안 될까?](../../backend/src/main/resources/tutor/tutorials/tutorial-3-1.json) | 매수 대기와 체결이 현금·예약액에 미친 영향을 읽고 별도 계좌의 취소 사례와 비교한다. | 2 + 2 | 2/2 | `cash-and-holding-change`, `deposit-and-orderable-cash` |
| [3-2 더 비싸게 팔았는데 왜 손해일까?](../../backend/src/main/resources/tutor/tutorials/tutorial-3-2.json) | 정산서에서 가상 수수료와 거래세를 찾아 매매차익과 순손익의 차이를 설명한다. | 0 + 3 | 1/1 | `trading-cost` |
| [3-3 금요일에 판 주식, 언제 돈이 들어올까?](../../backend/src/main/resources/tutor/tutorials/tutorial-3-3.json) | 휴장일이 다른 두 달력과 출금 내역에서 결제일과 첫 출금 가능 시점을 찾는다. | 0 + 4 | 1/1 | `settlement` |
| [3-4 판 돈으로 다른 주식을 바로 살 수 있을까?](../../backend/src/main/resources/tutor/tutorials/tutorial-3-4.json) | 재사용이 허용된 사례에서 주문 가능 금액과 결제 후 출금 가능 금액을 구분한다. | 0 + 2 | 2/2 | `deposit-and-orderable-cash`, `settlement` |
| [5-1 음봉인데 주가가 올랐다고?](../../backend/src/main/resources/tutor/tutorials/tutorial-5-1.json) | 고가·저가를 찾고 당일 봉과 전일 대비 등락률에 쓰는 기준 가격을 구별한다. | 0 + 4 | 2/2 | `candlestick`, `price-change-rate` |
| [5-2 차트에서 가격 외에 무엇을 볼 수 있을까?](../../backend/src/main/resources/tutor/tutorials/tutorial-5-2.json) | 거래량 변화와 종가의 이동평균선 대비 위치를 읽고 자료가 뒷받침하는 사실을 고른다. | 0 + 3 | 2/2 | `volume`, `moving-average` |
| [5-3 매일 양봉인데 주봉은 음봉?](../../backend/src/main/resources/tutor/tutorials/tutorial-5-3.json) | 일봉에서 주봉의 네 가격을 찾고 주간 방향과 최근 5일 평균을 각각 해석한다. | 0 + 6 | 2/2 | `candlestick`, `moving-average` |

## 수업과 자료 작성

- [ID·정렬 합의](https://github.com/whoisyourbias/Trade101/issues/166#issuecomment-7932247079)에 따라 `tutorial-<영역>-<순번>.json` 한 파일에 수업 하나를 둔다. 파일명에서 확장자를 뺀 값이 `id`다. `order`는 영역 번호 × 100 + 순번이다. 3-4(304)와 5-1(501) 사이에 포트폴리오 401~404가 온다.
- 수업에는 `area`, 제목·설명·예상 시간, 개념 목록, 시나리오, 단계, 완료 퀴즈가 있다. 시나리오의 가상 종목마다 고유한 식별자와 같은 길이의 양수 가격 배열을 둔다. 단계의 `tick`은 배열 안에서 0부터 시작하며 앞 단계보다 작아질 수 없다.
- [#170 단계 작성 규칙](2026-12-22-tutorial-answer-steps-design.md#단계-작성)에 따라 각 단계에 수업 내 고유한 `id`, `type`, `tick`, 개념 하나와 안내를 둔다. `INFO`는 안내 전용이다. `ACTION`과 `ANSWER`는 필수이며 주문 조건이나 답을 모두 알려 줄 때만 `guided=true`로 둔다. 이 분류는 재시도 단서를 보더라도 유지된다.
- 안내·자료·보기만으로 답 하나를 정할 수 있도록 비교 시점, 단위, 거래 조건을 제시한다. 공개된 항목의 ID, 보기 순서나 다른 문항이 정답을 드러내지 않아야 한다. [콘텐츠 작성 원칙](2026-12-21-ai-tutor-redesign.md#콘텐츠-작성-원칙)에 따라 가상 종목과 금액을 쓰고 실제 종목명·매매 권유·수익 전망은 제외한다. 3-2의 수수료와 거래세는 가정한 값이다. 실제 요율을 인용할 때는 출처와 확인일을 남긴다.

### 내 실습 잔고와 예시 자료

| 자료 | 판단 기준 | 바뀌는 상태 |
|---|---|---|
| 내 실습 잔고 (`PORTFOLIO`) | 단계 진입 시점까지 유효한 주문과 체결을 반영한 잔고. 현금·보유 수량과 예약·가용분을 구분한다. | 실습 주문과 시세 진행에 따라 바뀐다. 재시도할 때 같은 시점의 잔고를 사용한다. |
| 가상 예시 (`EXAMPLE`) | 미리 작성한 호가별 체결, 부분체결, 정정·취소, 비용, 결제 자료. 비교표는 각 행의 조건을 설명한다. | 자료에서만 상태가 달라진다. 답변으로 실습 계좌의 잔고나 대기 주문을 바꾸지 않는다. |

예를 들어 3-1에서 내 실습 계좌는 매수 대기 주문이 남아 있다. 마지막 단계에서 보여 주는 취소 전후의 두 행은 별도 계좌다. 회원이 그 자료를 읽고 제출한 뒤에도 원래 대기 주문은 남아 있어야 한다.

## 판정과 학습 이력

1. [자료 형식](2026-12-22-tutorial-answer-steps-design.md#자료-형식) 하나와 `answerSpec`을 짝지어 칸 선택(`SELECT`), 보기 선택(`CHOICE`), 단위가 있는 수치 입력(`NUMBER`) 중 하나로 답한다. `ANSWER`의 비공개 `expected`는 객체 하나다. `ACTION`은 허용 주문, 판정 조건 배열과 모범 주문을 둔다.
2. 정답이면 근거를 설명한다. 첫 오답이면 잔고를 유지하고 정답을 밝히지 않는 단서만 준다. 두 번째 오답이면 정답과 근거를 보여 주며, 주문 단계에서만 모범 주문을 한 번 적용한다. 거절·형식 오류는 시도를 소모하지 않는다.
3. 모든 필수 단계가 `CORRECT` 또는 `EXHAUSTED`로 끝나면 **수업 완료**를 저장하고 퀴즈를 연다. 재시도까지 여러 번 제출해도 완료 회차의 단계별 결과는 실습당 한 건이다. 중도 이탈한 실습은 평가에 넣지 않는다.
4. 한 문항에 개념 하나, 보기 네 개, 정답 하나와 해설을 둔다. **퀴즈 통과**는 정답당 1점으로 `passScore` 이상일 때다. 완료 회차당 한 번 제출한다. 미제출·불통과여도 수업 완료는 유지하며 통과해도 오답 개념을 알려 준다.
5. **개념 숙달**은 [#172의 평가](../verification/concept-learning-evaluation.md)가 문항별 최신 결과로 판정한다. [숙달 기준](2026-12-21-ai-tutor-redesign.md#숙달-기준)은 진척도와 최종 정답률 각각 100%, 독립 평가 문항 3개 이상, 퀴즈 정답 1개 이상이다. 예를 들어 2-5에서 퀴즈 두 문제를 맞히면 수업의 퀴즈는 통과하지만 틀린 문항의 개념은 다시 확인해야 한다.

### 개념별 문항 수와 수업별 퀴즈

| 검사 단위 | 통과 조건 | #166 배정 |
|---|---|---|
| 개념 | 개념마다 서로 다른 독립 실습과 퀴즈를 합쳐 3개 이상, 그중 퀴즈 1개 이상 | 15개 개념에 독립 실습 46개와 퀴즈 27개. 안내대로 주문하는 8개는 독립 문항에서 제외 |
| 수업과 개념의 조합 | 위 표에 배정한 개념마다 해당 수업 퀴즈에서 다른 자료나 수치로 최소 한 번 재확인 | 기본 용어·주문·결제·차트 순으로 6·7·6·6쌍. 실제 문항은 7·8·6·6개 |

평가 문항은 `(tutorialId, kind, itemId)`로 구분한다. `kind`는 실습 또는 퀴즈, `itemId`는 단계 또는 문항 ID다. 재시도·재수강을 반복해도 문항 수는 늘지 않는다. 수업의 `concepts`는 실습과 퀴즈에서 참조한 개념의 합집합과 일치해야 한다. 1-2의 `stock-price`는 퀴즈에서만 등장한다.

홈은 수업 영역으로 분류하고 평가는 [#172가 등록한 개념의 영역](https://github.com/whoisyourbias/Trade101/issues/166#issuecomment-7915541261)으로 집계한다. 5-1에서 등락률은 기본 용어, 1-1에서 체결 후 현금·보유 수량 변화는 결제 영역에 들어간다. #173의 문항을 합쳐 #166의 부족분을 채우지 않는다.

## 기존 수업 보관

[보관 디렉터리](../../backend/src/main/resources/tutor/archive/tutorials/)로 `tutorial-01`·`tutorial-02`·`tutorial-03`의 원본을 옮긴다. 파일 내용과 수업·단계·퀴즈 ID를 유지한다. 01과 1-1, 02와 4-2, 03과 3-1은 각각 다른 수업이다. 예전 완료나 정답을 새 수업으로 승계하지 않는다.

- 홈의 전체·완료·미완료 목록은 활성 수업만 보여 준다. 회원이 이전 ID로 상세·잔고·판정·완료를 요청하거나 과거 회차로 퀴즈를 제출하면 404를 반환한다.
- [완료·퀴즈 테이블](../../backend/src/main/resources/db/migration/V9__tutor_learning_history.sql)과 [단계별 결과](../../backend/src/main/resources/db/migration/V10__tutorial_step_results.sql)는 그대로 둔다. 새로운 열이나 이력 이동 없이 활성 문항과 일치하는 결과만 평가한다.
- 같은 활성 이력을 가진 두 회원은 보관 이력 유무와 무관하게 완료 상태·진척도·최종 정답률·숙달 결과가 같아야 한다. [원본 대조 및 연동 결과](../verification/tutor-content.md)에서 확인할 수 있다.
