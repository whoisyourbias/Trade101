# 문제 해결과 검증, 구현 결과와 회고

[보고서 목차](README.md) · 39~50쪽

## 7. 기술적 문제와 해결 과정

### 39쪽 · 7.1 접수된 주문이 결과 미확인으로 남은 이유

주문 결과를 저장하는 작업과 처리 기한이 지난 로그를 정리하는 작업이 서로 가진 잠금을 기다렸다.

- **결과 저장**  주문 로그의 기본키에 먼저 잠금을 걸고 상태 인덱스를 갱신하려 했다.
- **만료 처리**  상태 인덱스를 먼저 훑으며 잠금을 건 뒤 같은 행의 기본키 잠금이 풀리기를 기다렸다.
- **사용자 영향**  MySQL이 결과 저장을 중단했다. 외부에서는 이미 접수한 주문인데 화면에서 접수 여부를 알기 어려웠다.

MySQL 교착 로그에서 두 쿼리의 잠금 획득 순서를 확인했다. 처리 중인 행이 만료 범위 끝에서 잡히며 순환 대기가 생겼다. 접수가 불명확한 상태에서 주문을 자동 재전송하면 같은 주문이 두 번 나갈 수 있다.

근거 · [교착 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-order-placement.md#L104-L112) · [#133](https://github.com/whoisyourbias/Trade101/pull/133) · [주문 로그](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/domain/order/service/OrderLogService.java)

### 40쪽 · 7.2 만료 처리가 결과 저장을 기다리지 않게 한 방법

이미 다른 작업이 사용 중인 행은 다음 만료 검사에서 다시 확인할 수 있다.

- **변경 전**  만료 조건에 맞는 행을 범위로 찾아 한 번에 갱신했다.
- **변경 후**  FOR UPDATE SKIP LOCKED로 잠기지 않은 대상만 먼저 고른 뒤 기본키로 갱신했다.
- **선택 이유**  주문 결과를 지금 기록하는 일이 더 시급하다. 잠겨 있는 행의 만료 판단은 잠시 미룰 수 있다.

행 잠금을 고정해 결과 저장과 만료 처리를 동시에 시도했다. 수정 전에는 결과 저장에서 교착이 재현됐고, 수정 후에는 잠긴 만료 대상을 건너뛰면서 접수 결과를 보존했다.

근거 · [교착 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-order-placement.md#L104-L112) · [#133](https://github.com/whoisyourbias/Trade101/pull/133)

### 41쪽 · 7.3 동일한 부하에서 교착이 재현됐는가

32개 스레드가 각 150건을 요청하는 동안 5ms마다 만료 처리를 실행했다. 변경 전후 각각 두 번 측정했다.

| 회당 4,800건 | 변경 전 1회 | 변경 전 2회 | 변경 후 1회 | 변경 후 2회 |
| --- | --- | --- | --- | --- |
| DB 교착 | 13건 | 34건 | 0건 | 0건 |
| 접수 후 결과 미확인 | 7건 | 7건 | 0건 | 0건 |

**모의 응답을 사용한 MySQL 부하 시험이다. 변경 후에는 두 차례 모두 4,800건씩 접수 결과를 저장했다.**

12월 17일 깨끗한 MySQL과 가짜 키움 접수 응답을 사용했다. 변경 후 두 번 모두 각 4,800건이 접수 상태로 남았다. 운영 중 교착이 영원히 발생하지 않는다는 보장은 없으며, 키움 서버의 처리 성능을 측정한 시험도 아니다.

근거 · [교착 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-order-placement.md#L104-L112) · [#133](https://github.com/whoisyourbias/Trade101/pull/133)

## 8. 테스트와 검증

### 42쪽 · 8.1 검증 환경마다 확인할 수 있는 범위

같은 기능도 서버 로직, 실제 외부 응답, 브라우저에서 관찰한 결과를 나눠 기록했다.

| 검증 환경 | 확인한 내용 | 해석할 때 주의할 점 |
| --- | --- | --- |
| JUnit과 MySQL | 중복 주문과 동시 저장, 채점과 실패 복구 | 외부 API는 대역으로 재현 |
| Vitest와 Chrome | 화면 전환, 입력 보존, 오류 안내 | 가상 응답과 실제 연결 구별 |
| 키움 모의 서버 | 실제 주문 응답, 체결과 잔고 이벤트 | 시장 시간과 표본에 따라 달라짐 |
| GMS와 모델 평가 | 고정 이력에서 생성한 리포트 문장 | 실제 회원의 학습 효과는 미측정 |

기본 서버 테스트는 외부 키움 주문과 GMS 실연동 태그를 제외한다. 자동 검사로 각 실패를 반복 재현하고, 별도 연동 기록을 통해 외부 서비스의 응답을 대조했다. 서로 다른 커밋에서 기록한 테스트 수를 더하지 않는다.

근거 · [서버 구성](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/build.gradle.kts) · [주문 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/stock-order-placement.md) · [퀴즈 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-completion-quiz.md) · [문장 실험](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report-quality.md)

### 43쪽 · 8.2 실제 화면과 저장 결과를 대조한 기록

사용자가 보는 값과 서버가 저장한 결과를 각각 확인했다.

| 검증 대상 | 환경과 시점 | 관찰 결과 |
| --- | --- | --- |
| 학습 채점 | 12월 22일 검수 회차 | 채점·저장 검사 330건과 회귀 검사 50건 통과 |
| 화면 대조 | 수업 18개, 단계 87개 | 가상 계좌와 표에 나온 값을 Vue 화면에서 추출 |
| 개념 영상 | 12월 23일 Chrome | 18개 수업을 두 화면 너비에서 확인해 총 36조합 점검 |
| 공용 시세 | 12월 22일 AWS 스테이징 | 25초 동안 약 1,500건 수신, 19종목 모두 갱신 |

검수 회차의 서버 검사는 첫 오답과 재시도, 시도 소진, 잔고 문항과 퀴즈 보기 등을 포함한다. 영상은 1,366px과 390px로 확인했고 실제 휴대전화 시험과 구별한다. 스테이징 검증은 당시 배포본의 관찰이다.

근거 · [고정 이력](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/tests.json) · [영상 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-intro/README.md) · [스테이징](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/staging-deploy.md) · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md)

### 44쪽 · 8.3 HTTP 200으로 돌아온 주문 거절

12월 18일 장중 키움 모의투자에서 정정과 취소를 8번 시험했다. 모두 HTTP 200이었지만 6건을 거절했다.

| 원주문의 상태 | 정정·취소 결과 | 판정 근거 |
| --- | --- | --- |
| 미체결 1주에 1주 요청 | 각 1건 접수 | 새 주문번호를 받았다. |
| 미체결 1주에 2주 요청 | 각 1건 거절 | 정정 또는 취소할 수량을 초과했다. |
| 이미 전량 취소 또는 체결 | 각 2건 거절 | 대상 수량이 남아 있지 않았다. |

**접수 여부는 업무 응답과 주문번호로 판정한다. 시험 조건을 정해 수집한 6건을 서비스 전체 거절률로 해석할 수 없다.**

정상 응답에서는 업무 코드 0과 새 주문번호를 확인했다. 거절 여섯 건에서는 업무 코드 20과 거절 식별자를 확인했다. 통신 결과와 주문 결과를 구분해야 한다. 이 수집 시험은 키움 API를 직접 호출해 수행했다.

근거 · [정정 관찰](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-amend-cancel-probe.md) · [정정 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-17-order-amend-cancel-design.md) · [주문 규약](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/api/api-spec.md)

## 9. 최종 구현 결과

### 45쪽 · 9.1 수업 선택과 학습 상태 확인

튜터 홈에서 수업 목표와 예상 시간을 확인하고 원하는 주제를 직접 고른다.

- **목록과 필터**  기본 용어, 주문, 결제, 포트폴리오, 차트 수업을 완료 여부로 좁힌다.
- **실습 진입**  잘못 넣은 주문 수업을 선택하면 정정과 취소의 차이를 확인하는 연습을 시작할 수 있다.

> 화면 · 수업 18개와 예시 진도를 표시한 튜터 홈

회원은 전체 18개 중 완료한 수업과 미완료 수업을 확인한다. 실제 Vue 빌드에 수업 JSON과 예시 완료 상태를 주입했다. 화면 속 완료 건수는 실제 사용 통계가 아니다.

근거 · [튜터 홈](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/views/tutor/TutorHomeView.vue) · [라우터](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/router/index.ts) · [2-3 수업](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/tutorials/tutorial-2-3.json) · [학습 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-tutor-screens.md)

### 46쪽 · 9.1 학습 리포트에서 풀이 과정을 확인하는 법

개념별 정답률과 설명을 함께 읽으면 힌트를 받고 맞힌 문제를 다시 찾아볼 수 있다.

- **평가표**  정정과 취소에서 다섯 문항을 모두 맞혀 숙달로 표시한 예시다.
- **보완할 점**  취소 창을 연 뒤 추가로 체결된 상황에서 다시 시도한 사실을 짚는다.

> 화면 · Vue 화면에 예시 응답을 넣었다. 본문은 설명용 문구다.

실제 Vue 리포트 컴포넌트에 한 개념으로 축소한 예시 응답을 넣었다. 문장도 화면 설명용 예시다. GMS 실험의 원문 결과는 37~38쪽에서 다뤘다. 실제 회원 요청부터 GMS와 DB를 거쳐 화면에 표시하는 전체 연동은 추가 확인이 필요하다.

근거 · [리포트 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/views/tutor/TutorReportView.vue) · [튜터 API](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/api/tutor.ts) · [발행 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report.md) · [문장 실험](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report-quality.md)

### 47쪽 · 9.2 요구사항별 구현과 검증 범위

각 기능을 구현한 근거와 실제 환경에서 추가 확인할 부분을 함께 정리했다.

| 요구사항 | 확인한 구현과 동작 | 추가 확인 |
| --- | --- | --- |
| F1  인증 | 이메일 인증, 세션과 키 연결 구현 | 스테이징 가입 메일 수신과 키 등록 |
| F2  시세 | 종목 검색, 차트와 장중 현재가 대조 | 동시 접속자가 많을 때의 지연 |
| F3  주문 | 주문 패널, 체결 조회와 정정·취소 응답 확인 | 배포 환경에서 회원 주문 전 과정 |
| F4  계좌 | 포트폴리오 화면과 키움 잔고 이벤트 확인 | 계좌별 빈 값과 연속 조회의 실환경 재현 |
| F5  학습 | 18개 수업과 퀴즈, 개념별 채점 검증 | 처음 보는 문제에서도 원리를 적용하는지 |
| F6  리포트 | 발행 API와 화면 구현, 고정본으로 문장 평가 | 개편한 수업으로 발행부터 화면까지 확인 |

완료 여부는 소스와 검증 기록을 함께 보고 판단했다. 오래된 미검증 목록이 있더라도 이후의 별도 관찰 결과가 있는 항목은 구분했다. 보고서에 구현 범위 전체를 대표하는 단일 성공률은 쓰지 않았다.

근거 · [스테이징](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/staging-deploy.md) · [시세 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/stock-detail-sse.md) · [주문 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/stock-order-placement.md) · [정정 관찰](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-amend-cancel-probe.md) · [잔고 관찰](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-holding-update.md) · [계좌 조회](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-account-query.md) · [발행 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report.md) · [문장 실험](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report-quality.md)

## 10. 프로젝트 회고

### 48쪽 · 10.1 프로젝트에서 확인한 성과

모의투자에서 마주치는 판단을 수업으로 옮기고, 그 판단을 실제로 물어보는지 검토했다.

- **모의투자**  체결 수량과 현재 잔량을 구분했다. 주문 접수 후 결과를 잃을 수 있는 잠금 문제도 재현하고 수정했다.
- **학습 콘텐츠**  102문항을 검토해 78개를 바꿨다. 3주를 계산한 뒤 정정과 취소를 고르는 이유까지 확인할 수 있다.
- **학습 피드백**  같은 만점이라도 재시도 여부를 따로 기록했다. 고정 이력 실험에서 평가자들은 두 설명을 구별했다.

서비스의 성과는 실제로 구현하고 확인한 동작과 검수 과정이다. 실제 사용자 성취도, 수익률 개선 또는 AI의 투자 판단 능력은 측정하지 않았다.

근거 · [교착 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/kiwoom-order-placement.md#L104-L112) · [문항 적용](https://github.com/whoisyourbias/Trade101/pull/190) · [문장 실험](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report-quality.md)

### 49쪽 · 10.2 다음 검증에서 답해야 할 질문

현재 데이터로는 초보자가 새로운 상황에서도 같은 원리를 적용할 수 있는지 알 수 없다.

- **학습 효과**  기존 문제와 수정 문제를 서로 다른 집단에 제시하고 처음 보는 주문에서 선택 이유와 정답을 비교한다.
- **리포트 정확성**  교체한 문항으로 이력을 다시 만든다. 비슷한 문항의 결과를 섞는 오류가 반복되는지 확인한다.
- **배포 환경**  스테이징의 가입 메일부터 계좌 연결과 주문 확인까지 한 흐름으로 점검한다.

제안 단계다. 학습 검증에서는 힌트 사용 여부도 기록하고 새로운 상황에 적용한 근거를 사람이 평가한다. 리포트는 같은 입력을 여러 번 생성해 사실 오류와 표현 차이를 분리하고, 미제출 퀴즈를 강점으로 볼 수 있는지 평가 기준도 맞춰야 한다.

근거 · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md) · [문장 실험](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report-quality.md) · [스테이징](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/staging-deploy.md)

### 50쪽 · 10.3 팀원별 회고 초안

두 사람이 맡았던 구현에서 다음 작업에도 적용할 수 있는 교훈을 정리했다.

- **강명환  ·  팀장, 풀스택**  정답을 가려도 뺄셈만으로 맞힐 수 있는 문제가 있었다. 다음에는 문항을 만들 때부터 정답과 함께 어떤 오개념을 구별할지 적어 두고, 수업 전체에서 답이 노출되는지도 확인한다.
- **장익환  ·  풀스택**  서버가 채점 결과를 고정해도 AI가 비슷한 두 지문을 섞을 수 있었다. 다음에는 문장별로 근거가 된 답안까지 대조해 첫 시도와 재시도를 구별한다.

**구현 기록을 바탕으로 정리한 제안으로, 두 팀원의 확인이 필요하다.**

기여 기록에서 도출한 회고 제안이며 당사자가 작성한 소감이나 직접 인용이 아니다. 팀 검토에서 각자 가장 어려웠던 선택과 다음에 바꿀 점을 확인한 뒤 확정한다.

근거 · [변경 이력](https://github.com/whoisyourbias/Trade101/commits/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/) · [#190](https://github.com/whoisyourbias/Trade101/pull/190) · [#192](https://github.com/whoisyourbias/Trade101/pull/192) · [문장 실험](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report-quality.md)
