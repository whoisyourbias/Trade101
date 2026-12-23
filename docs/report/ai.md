# AI로 만든 문항의 검증과 학습 리포트

[보고서 목차](README.md) · 21~38쪽 · [문항 원문과 수정본, 배점 검산](questions.md)

## 6. AI 문항 검증과 학습 코치

### 21쪽 · 6.1 AI가 맡은 두 가지 일

수업을 만들 때는 문항을 고치고, 회원이 학습을 마친 뒤에는 풀이 기록을 설명한다.

| 구분 | 수업 제작 중 문항 검수 | 학습 후 리포트 발행 |
| --- | --- | --- |
| 입력 | 지문, 제출 전 화면, 보기와 학습 목표 | 서버가 확정한 문항별 결과와 개념 평가 |
| AI 역할 | 문제를 독립적으로 풀고 수정 후보를 작성·평가 | 첫 시도와 재시도 차이를 문장으로 설명 |
| 결정권 | 팀이 수정본을 골라 수업 파일에 반영 | 서버가 정오와 숙달을 결정하고 응답을 검사 |
| 확인할 오류 | 산수만으로 통과하거나 답이 노출되는 문제 | 재시도 정답을 첫 시도 정답으로 잘못 설명 |

제작 시점의 Claude와 Codex 검수 자료는 제품이 매 수강 때 새 문제를 생성한다는 뜻이 아니다. 회원은 검토를 거쳐 반영된 고정 수업을 푼다. 리포트는 별도로 SSAFY GMS를 이용한다.

근거 · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md) · [문항 적용](https://github.com/whoisyourbias/Trade101/pull/190) · [발행 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-22-ai-learning-report-design.md) · [생성 규칙](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/report-instructions.md)

### 22쪽 · 6.2 정답을 맞힌 문제도 다시 검토한 이유

두 모델은 정답을 보지 않고도 각각 102개를 모두 맞혔다. 교육 기준으로 두 모델이 함께 유지를 권한 원문은 16개였다.

- **102개**  18개 수업의 독립 실습 61개와 퀴즈 41개를 검토했다.
- **16개**  원문 그대로도 학습 목표를 확인할 수 있다고 두 평가자가 판단했다.
- **86개**  수정 23개, 교체 2개, 재검토 61개에 대해 수정 후보를 검토했다.

정답을 맞히는 일과 좋은 문제인지 판정하는 일은 다르다. 예컨대 주문 수량에서 체결 수량을 빼서 답을 맞혀도 취소와 정정을 구분할 수 있는지는 드러나지 않는다. 안내 10개와 따라 하기 16개는 수업 흐름만 확인해 102개에서 제외했다.

근거 · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md) · [문항별 근거](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/REPORT.md) · [검증 논의](https://github.com/whoisyourbias/Trade101/pull/169#discussion_r4998407245)

### 23쪽 · 6.2 풀이 모델에게 실제로 보여 준 정보

정답을 가린 상태에서도 학습자가 보는 자료만으로 답을 하나로 정할 수 있는지 확인했다.

- **준비**  Spring에서 모범 주문을 재생하고 Vue에서 87개 단계의 제출 전 화면을 추출했다.
- **제공**  수업명, 지문과 보기를 제공했다. 실습에는 앞선 지시문, 시세표와 가상 잔고 등 화면 자료를 더했다.
- **제외**  정답과 해설, 첫 힌트, 내부 보기 ID와 이후 시세는 숨겼다. 다른 모델의 답도 보여 주지 않았다.

화면 자료가 불완전했던 첫 평가 회차는 폐기했다. 새 회차에서는 같은 수업의 뒤 문항이 앞 문제의 단서가 되지 않도록 요청을 나눴다. 차트는 수치표로 전달했으므로 이 검사가 시각적 가독성까지 보장하지는 않는다.

근거 · [기준 버전](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/manifest.json) · [평가 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/method.json) · [입력 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/screens.json) · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md)

### 24쪽 · 6.2 문항을 평가한 열 가지 기준

항목별 0~2점, 총 20점이다. 판단의 근거가 무엇인지와 실제로 그 근거를 찾아야 하는지를 나눠 봤다.

| 확인 대상 | 채점 기준 | 검토 질문 |
| --- | --- | --- |
| 교육 설계 | 학습 목표, 선수 지식 | 수업에서 배운 내용으로 풀 수 있는가? |
| 문제 성립 | 자료 충분성, 정답 유일성 | 화면에 있는 정보로 답이 하나로 정해지는가? |
| 판단 과정 | 판단 필요성, 독립성 | 문구를 복사하거나 숫자만 빼도 맞힐 수 있는가? |
| 피드백 | 오답 품질, 힌트·해설 | 틀린 보기가 어떤 오개념을 드러내는가? |
| 다른 상황 적용 | 응용 가능성, 금융 정확성 | 가격이나 시점이 달라져도 설명이 맞는가? |

평가자별로 17~20점은 유지, 13~16점은 수정, 0~12점은 교체다. 두 평가가 엇갈리거나 정답 불일치나 중대 오류가 있으면 검토 대상으로 남긴다. 판단 필요성은 복사·산수 0점, 제한된 해석 1점, 근거를 골라 판단 2점이다.

근거 · [평가 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/method.json) · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md)

### 25쪽 · 6.2 가상 학습자 12종과 힌트 재시도

각 모델에 입문자와 계산 의존형 등 12개 프로필을 부여했다. 실습에서 틀리거나 답을 보류하면 힌트를 한 번 줬다.

| 원문 102개 | Claude 계열 | Codex 계열 |
| --- | --- | --- |
| 첫 풀이 정답 | 1,208 / 1,224 | 1,133 / 1,224 |
| 실습 힌트 후 정답 | 4 / 4 | 51 / 51 |
| 독립 풀이 정답 | 102 / 102 | 102 / 102 |

**가상 풀이 결과는 실제 초보자의 정답률이나 학습 효과를 나타내지 않는다.**

완전 입문자는 팔 수량과 남길 수량을 혼동하고, 계산 의존형은 비교 기준을 놓칠 수 있도록 설정했다. 특정 오답을 강제하지 않았다. 첫 풀이의 분모는 102문항 × 12개 프로필이다. 실습의 오답·보류만 힌트를 주고 한 번 더 물었다. 퀴즈는 재시도하지 않는다.

근거 · [평가 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/method.json) · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md)

### 26쪽 · 6.2 수정안 154개를 서로 다시 평가한 방법

86문항 중 68개에는 두 모델이 모두 수정안을 냈고, 나머지 18개에는 한쪽만 제안했다.

- **작성자 정보 차단**  작성자와 기존 점수를 가리고 두 평가자가 같은 후보를 각각 검토했다.
- **독립 풀이**  두 모델이 각각 수정안 154개를 모두 맞혔다. 별도로 12개 프로필로 후보를 다시 풀었다.

> 화면 · 검수 도구에서 2-3 퀴즈의 원문과 두 후보를 비교한 화면

Claude는 수정안 83개, Codex는 71개를 냈다. 검토자에게는 앞뒤 수업의 흐름까지 제공해 다음 문제의 답을 노출하는지 살폈다. 풀이 모델에는 교체된 한 문항만 제시했다. 작성과 평가에 같은 계열의 모델이 참여하므로 공통 편향이 남을 수 있다.

검토 모델은 Claude Opus와 GPT-6.3 Astra, 수정안 작성 모델은 Claude Sonnet과 GPT-6.2 Sol이었다. 작성자 정보와 이전 점수를 가렸지만 같은 계열 모델로 평가했기 때문에 실제 초보자의 반응과 다를 수 있다.

근거 · [교차 집계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/cross/summary.json) · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md) · [검수 도구](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/index.html)

### 27쪽 · 6.2 정정할 수량을 알면 주문도 바꿀 수 있을까?

2-3 퀴즈에 ‘남은 3주도 더 싸게 사고 싶다’는 조건을 더했다. 점수는 Claude와 Codex 순이다.

- **원문  12점 / 16점**  “추가 체결이 없다면 가격을 정정할 수 있는 최대 수량은?” 3주가 나오는 보기는 하나였다.
- **수정본  18점 / 20점**  3주를 취소할지, 3주의 지정가를 낮출지 고른다. 계속 사려면 주문을 유지하는 정정이 맞다.

> 화면 · 반영한 퀴즈. 3주 취소와 3주 정정이 함께 보인다.

점수 순서는 Claude, Codex다. 원문은 정답 보기에만 미체결 3주가 있었다. 수정본에서는 두 보기에 모두 3주가 나온다. 수량이 맞아도 매수 의사를 놓치면 취소를 고르게 된다. 판단 필요성은 두 평가자 모두 0점에서 각각 1점과 2점으로 올랐다.

근거 · [2-3 원문](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-3.json) · [2-3 수업](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/tutorials/tutorial-2-3.json) · [문항별 근거](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/REPORT.md) · [퀴즈 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/views/tutor/TutorQuiz.vue)

### 28쪽 · 6.2 시장가의 뜻을 아는 것과 체결가를 읽는 것

2-1 실습에서 10,000원에 8주, 10,100원에 6주가 매도 대기 중이다. 10,100원까지 허용하고 지금 10주를 사고 싶다.

| 가상 풀이 24건 | 관찰 결과 | 어떤 판단이 필요했나 |
| --- | --- | --- |
| 원문 | 24건 모두 정답 | 시장가라는 이름만 고르면 됐다. |
| 수정본 | 20건 정답, 4건 오답 | 10,000원에 8주, 10,100원에 2주가 체결된다. |
| 틀린 실습에 힌트 제공 | 4건 모두 재시도 정답 | 낮은 매도 호가부터 수량을 다시 셌다. |

**오답 4건도 모두 시장가를 골랐다. 3건은 현재가에 전량 살 수 있다고 봤고, 1건은 호가 순서를 거꾸로 읽었다.**

호가가 그대로이고 일부를 10,100원에 사도 좋다는 조건이 있다. 10,000원 지정가라면 8주만 거래된다. 가격 제한과 즉시 전량 매수 중 무엇을 우선하는지, 표에 그만한 물량이 있는지 판단해야 한다. 실제 체결가를 보장하는 예측이 아니다. 원문 평점은 8점과 14점, 수정본은 18점과 19점이었다. 프로필 12종을 두 모델로 각각 실행한 결과다. 오답 4건은 모두 시장가를 선택했다.

근거 · [2-1 원문](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-1.json) · [2-1 수업](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/tutorials/tutorial-2-1.json) · [문항별 근거](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/REPORT.md) · [원문 풀이](https://github.com/whoisyourbias/Trade101/tree/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/learner) · [학습자 기록](https://github.com/whoisyourbias/Trade101/tree/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/cross/learner) · [힌트 후 풀이](https://github.com/whoisyourbias/Trade101/tree/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/cross/retry)

### 29쪽 · 6.2 일부를 판 뒤에도 손익을 구분할 수 있을까?

4-2 퀴즈는 보유 중인 주식의 손익 명칭을 묻던 문제에 일부 매도와 가격 하락을 추가했다.

- **매입 조건**  한 주에 5,000원씩 10주를 샀다. 수수료와 세금은 없다고 가정한다.
- **실현이익 3,000원**  6,000원에 판 3주는 주당 1,000원의 이익이 확정됐다.
- **평가손실 3,500원**  남은 7주의 현재가는 4,500원이다. 주당 평가손실 500원은 아직 가진 수량에만 적용한다.

원문은 5,000원에 산 주식을 보유 중이고 현재가가 6,000원일 때 손익의 이름을 물었다. 새 보기에는 이미 판 주식의 이익이 사라진다고 생각하는 경우와 10주 전부를 보유한 것으로 계산하는 경우를 구별해 넣었다. 평점은 16점과 17점에서 18점과 19점으로 바뀌었다. 가상 풀이의 첫 정답은 24건에서 22건이 됐다. 두 모델의 P07 응답 모두 이미 실현한 이익도 사라진다고 답했다.

근거 · [4-2 원문](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json) · [4-2 수업](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json) · [문항별 근거](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/REPORT.md) · [학습자 기록](https://github.com/whoisyourbias/Trade101/tree/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/cross/learner)

### 30쪽 · 6.2 고점을 찾는 문제에서 거래 범위를 읽는 문제로

5-1 실습은 최고가를 짚는 원문에서 특정 가격 이상으로 거래된 적이 있는지 묻는 문항으로 바뀌었다.

- **원문  10점 / 10점**  12월 21일 고가 칸을 찾으면 끝났다.
- **수정본  18점 / 18점**  그날 고가 10,800원이 기준 10,700원보다 높다. 종가 10,300원만 보면 장중 거래를 놓친다.

> 화면 · 일봉과 가격표를 함께 제시한 5-1 실습

오답을 고른 이유가 몸통 위 끝과 고가를 혼동했는지, 앞 날짜의 고가를 봤는지, 종가만 봤는지 드러나도록 구성했다. 수정안에서도 10,700원에 정확히 거래됐다는 결론은 낼 수 없다. 물은 것은 그 가격 이상에서 거래된 적이 있는지다.

근거 · [5-1 원문](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-1.json) · [5-1 수업](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/tutorials/tutorial-5-1.json) · [실습 화면](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/frontend/src/views/tutor/TutorStepPanel.vue) · [문항별 근거](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/REPORT.md)

### 31쪽 · 6.2 평균 18.5점인 후보를 제외한 이유

5-1의 두 번째와 세 번째 실습에서는 평균이 더 높은 후보에 중대한 문제가 있었다.

| 대상 | 제외한 후보의 문제 | 최종 선택 |
| --- | --- | --- |
| 두 번째 실습 | 해설에서 다음 실습이 묻는 전일 대비 기준을 알려 줬다. | 18.0점 후보 |
| 세 번째 실습 | 같은 종목, 같은 날짜의 전일 종가가 뒤 문항과 달랐다. | 18.0점 후보 |

**최종 반영은 승인 가능한 후보끼리 비교했다. 평균으로 71개를 고르고 동점 검토 후 7개를 더했다.**

세 번째 실습의 탈락 후보는 전일 종가 10,600원과 당일 종가 10,300원을 사용한다. 이때 전일 대비 약 2.83% 하락이다. 다음 문항은 전일 종가 10,000원으로 3% 상승이라고 설명한다. 두 후보 모두 평균 18.5점이었으나 이처럼 앞뒤 흐름을 해치는 오류를 먼저 걸러 냈다.

근거 · [차트 반례](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/cross/review/codex-codex-5-1.json) · [문항 적용](https://github.com/whoisyourbias/Trade101/pull/190) · [5-1 수업](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/tutorials/tutorial-5-1.json)

### 32쪽 · 6.2 문항 평점은 올랐고, 가상 풀이 정답률은 낮아졌다

교체한 78문항에 같은 학습자 프로필 12종을 적용했다. 두 모델이 버전별로 총 1,872번씩 풀었다.

| 비교 항목 | 원문 | 수정본 | 집계 기준 |
| --- | --- | --- | --- |
| 문항 평점 | 13.91점 | 18.73점 | 두 모델의 평균, 20점 만점 |
| 판단 필요성 | 0.60점 | 1.78점 | 풀이 근거를 직접 고르는지 평가, 2점 만점 |
| 첫 시도 정답률 | 97.1% | 90.8% | 1,872건 중 1,817건에서 1,700건으로 감소 |
| 힌트 후 정답 | 42 / 42 | 121 / 121 | 실습에서 틀리거나 보류한 경우만 재시도 |

**정답률만으로는 오개념이 드러난 경우와 지문이 어려워진 경우를 구별하기 어렵다. 실제 학습 효과는 별도 검증이 필요하다.**

원문 2,170점과 수정본 2,922점을 각각 156개 평가로 나눴다. 후보 선정에도 같은 점수를 썼으므로 선택 편향이 있다. 가상 풀이 결과는 선정 점수에 포함하지 않았다. 78문항 중 48개는 첫 정답 수가 줄었고, 23개는 같았으며 7개는 늘었다. 원문에서 답을 보류한 2건도 분모에 넣었다. 25쪽은 원문 전체 102개, 이 표는 반영한 78개만 비교한다.

[10개 항목 전체 점수와 재현 방법](questions.md#평가-결과-다시-계산하기)

근거 · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md) · [교차 집계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/cross/summary.json) · [문항 적용](https://github.com/whoisyourbias/Trade101/pull/190) · [평가 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/method.json)

### 33쪽 · 6.2 102문항 중 78개를 실제 수업에 반영

교체한 문항은 실습 53개와 퀴즈 25개다. 나머지 24개는 원문을 유지했다.

| 처리 | 문항 수 | 수업에서 확인한 상태 |
| --- | --- | --- |
| 처음부터 유지 | 16 | 두 평가자가 원문 유지를 권했다. |
| 교체 완료 | 78 | Claude안 50개와 Codex안 28개에 새 문항 ID를 부여했다. |
| 재작성 후 보류 | 8 | 수정본 재평가는 마쳤다. 수업에는 원문이 남아 있다. |

**자동 추천은 낮은 쪽 점수를 우선해 72개를 골랐다. 실제 반영은 승인 가능 여부와 평균, 동점 검토를 거쳐 78개로 정했다.**

중간 추천 72개는 두 평가자 중 더 낮은 점수를 우선하는 기준으로 나온 수다. 실제 반영은 승인 가능 여부와 평균, 동점 검토를 적용해 78개가 됐다. 수업 ID와 개념 배정은 유지했다. 3쪽의 취소 수량 실습은 재작성 후 보류한 8개 중 하나다.

근거 · [중간 추천](https://github.com/whoisyourbias/Trade101/pull/189) · [문항 적용](https://github.com/whoisyourbias/Trade101/pull/190) · [검수 기록](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/README.md) · [교차 집계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/cross/summary.json)

### 34쪽 · 6.3 진척도 100%여도 숙달하지 못한 경우

서버가 문제별 최신 결과를 바탕으로 진척도와 정답률을 계산한다. AI는 이 판정을 설명한다.

```mermaid
flowchart TD
    A[완료 이력과 퀴즈 제출] --> B[서버가 개념별 최신 상태 계산]
    B --> C{발행 요청}
    C -->|완료 이력 없음| N[422 발행 불가]
    C -->|마지막 완료와 제출 ID가 같음| OLD[저장본 반환]
    C -->|변경 있음| L[회원별 생성 권한 획득]
    L -->|생성 중| DUP[409 중복 요청]
    L -->|획득 성공| G[GMS 호출]
    G --> F{응답 형식과 길이 검사}
    F -->|실패| R[502 기존 저장본 유지]
    F -->|통과| D[새 평가와 문장 저장]
```

| 풀이 결과 | 진척도 | 최종 정답률 |
| --- | --- | --- |
| 안내에 따라 주문 완료 | 수행 | 제외 |
| 첫 시도 또는 재시도 정답 | 수행 | 정답 |
| 두 번 틀린 뒤 정답 적용 | 수행 | 오답 |
| 퀴즈 미제출 | 추가 진척 없음 | 미제출을 오답으로 세지 않음 |

**숙달에는 진척도와 최종 정답률 각 100%, 독립 문항 3개 이상 판정과 퀴즈 정답 1개 이상이 필요하다.**

개념별 진척도와 최종 정답률이 모두 100%이고, 판정한 독립 문항이 세 개 이상이며 퀴즈 정답이 하나 이상이어야 숙달이다. 고정 이력 P10에서 시도를 모두 소진하면 진척도가 100%여도 20개 개념 모두 학습 중이었다.

근거 · [학습 설계](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/design/2026-12-21-ai-tutor-redesign.md) · [평가 합의](https://github.com/whoisyourbias/Trade101/pull/169#discussion_r4997849585) · [평가 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/concept-learning-evaluation.md) · [고정 이력](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/tutor-curation/runs/2026-12-22-v2/tests.json)

### 35쪽 · 6.3 같은 5문제 만점, 다른 피드백

정정과 취소 개념을 평가한 가상 학습자 두 명은 최종 정답 수가 같았다. 차이는 첫 시도 기록에 남았다.

| 개념별 기록 | 학습자 A | 학습자 B |
| --- | --- | --- |
| 최종 정답 | 5문항 중 5문항 | 5문항 중 5문항 |
| 실습 첫 시도 정답 | 3문항 중 3문항 | 3문항 중 1문항 |
| 실습 재시도 | 필요 없음 | 2문항 모두 다시 풀어 정답 |
| 리포트의 근거 | 스스로 해결한 기록 | 추가 체결 후 취소 수량 등을 다시 판단한 기록 |

**첫 수업을 완료하면 리포트를 요청할 수 있다. 완료와 퀴즈 이력이 같으면 저장본을 다시 보여 준다.**

수정 전 고정본에서 2-3과 2-5에 걸친 정정과 취소 개념만 집계했다. 퀴즈 둘은 두 사람 모두 맞혔다. B는 2-3의 두 번째 실습과 2-5의 세 번째 실습을 다시 풀었다. 평가자 세 명 모두 해설 포함·제외 조건 각각에서 두 리포트 중 B를 찾아냈다.

예를 들어 **“취소 창을 연 뒤 추가로 체결된 주문에서, 힌트를 보고 확인 직전의 잔량을 다시 찾았어요.”**처럼 표현할 수 있다. 설명용 예문이다. B가 특정 오답을 골랐다고 추측할 수는 없다.

근거 · [A 이력](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/test/resources/tutor/report-eval/personas/A.json) · [B 이력](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/test/resources/tutor/report-eval/personas/B.json) · [문장 실험](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report-quality.md) · [입력 조립](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/domain/tutor/report/ReportPromptBuilder.java)

### 36쪽 · 6.4 AI 코치에 전달하는 기록과 지시문

서버가 어떤 실습을 다시 풀었는지 알려 주면 AI가 회원에게 그 의미를 설명한다.

- **입력**  문항 원문과 판정, 퀴즈 제출 상태, 회차별 변화와 숙달 이유를 전달한다.
- **금지한 추측**  왜 틀렸는지 지어내거나 미제출을 오답으로 바꾸지 않는다. 종목이나 다음 수업을 추천하지 않는다.
- **출력**  요약, 강점, 보완점, 조언을 쓴다. 서로 다른 회차를 비교할 수 있을 때만 변화도 덧붙인다.

예를 들어 같은 회차에서 틀렸다가 힌트로 해결한 경우에는 재시도라고 설명한다. 다른 회차에서의 성장을 뜻하지 않는다. 서버는 문장 필수값과 길이를 검사하고, 발행 실패 때 기존 저장본을 유지한다. 같은 회원의 동시 생성은 409로 막는다.

근거 · [생성 규칙](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/report-instructions.md) · [입력 조립](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/domain/tutor/report/ReportPromptBuilder.java) · [형식 검사](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/domain/tutor/report/ReportNarrativeValidator.java) · [발행 코드](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/domain/tutor/service/LearningReportService.java) · [발행 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report.md)

### 37쪽 · 6.5 리포트 10건의 문장 품질 평가

가상 학습자 5명과 해설 유무 두 조건으로 GMS 리포트 10건을 생성했다. AI 평가자 3명이 독립적으로 판정했다.

| 조건 | 합격 | 주의 | 불합격 |
| --- | --- | --- | --- |
| 해설 제외 | 3건 | 1건 | 1건 |
| 해설 포함 | 5건 | 0건 | 0건 |
| 전체 | 8건 | 1건 | 1건 |

**12월 23일 실험은 문항 개편 전 고정본을 사용했다. 개편 후 문항으로 생성한 리포트는 추가 평가가 필요하다.**

리포트 10건은 모두 생성됐고 4.8~13.9초가 걸렸다. AI 평가자 세 명이 독립적으로 검토하고 기준별 과반으로 판정했다. 해설 제외 조건에서 문항을 혼동한 불합격 한 건과 최신 회차 미제출을 강점에 넣은 주의 한 건이 있었다. 조건마다 한 번만 실행해 해설의 효과를 확정할 수 없다.

근거 · [문장 실험](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report-quality.md) · [발행 검증](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report.md)

### 38쪽 · 6.5 비슷한 두 문제를 섞어 쓴 리포트

같은 등락률을 묻는 두 문제에서 첫 시도와 재시도 기록을 잘못 연결한 사례다.

- **문항 1**  두 행에 표시된 +5%가 무엇을 뜻하는지 묻자 첫 시도에 맞혔다.
- **문항 2**  매입가가 다른데도 같은 +5%가 표시되는 이유는 다시 풀어 맞혔다.
- **실제 오류**  AI가 두 지문을 합쳐 두 번째 문제도 처음에 풀었다고 썼다. 보완점에는 재시도라고 적었다.

리포트가 형식과 길이 검사를 모두 통과해도 내용이 틀릴 수 있다. 검증 기록 D__no-expl에서 세 평가자가 모두 사실 오류를 지적했다. 개선안은 각 설명의 근거 문항 ID와 첫 시도 여부를 대조하는 것이다. 아직 서비스에 적용한 장치가 아니다.

근거 · [문장 실험](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/docs/verification/ai-learning-report-quality.md) · [형식 검사](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/java/com/trade101/domain/tutor/report/ReportNarrativeValidator.java) · [생성 규칙](https://github.com/whoisyourbias/Trade101/blob/1e8d155fa9ae1128713a7fe1bd2b90e4516478d1/backend/src/main/resources/tutor/report-instructions.md)
