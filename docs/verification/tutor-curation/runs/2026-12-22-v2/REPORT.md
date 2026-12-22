# 평가 기록 · 2026-12-22-v2

대상 커밋 [`ef677fe`](https://github.com/whoisyourbias/Trade101/tree/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6) · [검토 방법](../../README.md) · [대시보드 파일](../../index.html) · [원자료](sources.json)

Codex는 18개 수업 검토와 수정안 71개를 완료했습니다. Claude는 독립 풀이 102개, 수업 검토 12개와 가상 학습자 첫 풀이 377건까지 기록했습니다. 나머지 검토와 재시도, 수정안 생성은 중단했습니다. 두 모델의 검토가 모두 있어야 종합 권고를 표시합니다.

## 전체 결과

- 독립 문항 102개　유지 9건 · 수정 9건 · 교체 1건 · 재검토 43건 · 미평가 40건
- 안내·따라 하기 26개　참고 10건 · 재검토 3건 · 미평가 13건
- 팀 확정 0건 · 응답을 보존한 모델 호출 252건

| 모델 | 문항 검토 | 유지 / 수정 / 교체 | 독립 풀이 정답 | 가상 학습자 첫 정답 | 실습 힌트 후 정답 | 수정안 |
|---|---|---|---|---|---|---|
| Claude | 62/102 | 11 / 28 / 23 | 102/102 | 373/377 | 미실행 | 0 |
| Codex | 102/102 | 31 / 54 / 17 | 102/102 | 1133/1224 | 51/51 | 71 |

[화면 자료](screens.json)는 실제 Vue 컴포넌트에서 추출했다. 실습 61개에는 상단 시세와 계좌, 출처와 단위가 있는 표·카드, 선택 가능한 칸을 전달했다. 차트는 수치표로 전달했다. 완료 퀴즈 41개에는 수업명·질문·보기만 제공했다. [평가 지시문](method.json)과 각 원본 기록의 입력 해시를 대조했다.

독립 풀이와 12종의 가상 학습자 응답은 각각 집계한다. 점수 링크에서 모델별 10개 기준의 근거와 반례, 제안 전문을 확인할 수 있다.

17~20점은 유지, 13~16점은 수정, 0~12점은 교체다. 등급이 다르거나 중대 지적, 원자료 검토 의견, 독립 풀이 불일치 또는 같은 기준에서 2점 차이가 있으면 재검토한다.

## 문항별 수정안

[수정안 71개](drafts/)를 71개 문항에 연결했다. 대시보드의 **수정 전후 비교**에서 모델별 제안을 선택하고 직접 편집할 수 있다. [선택 재평가 실행 방법](../../README.md#선택한-수정본-재평가)

## 1-1 생애 첫 주식 거래

가상 시세와 계좌로 연습합니다. 주문서에서 가격과 수량을 읽고 목표 수량에 맞춰 사고팔아 보세요. 거래 비용은 없습니다.

원자료 대조　s1의 전일 종가 9,800원 대비 현재가 10,000원의 상승률은 소수 둘째 자리에서 2.04%다. s2~s7에서 비용 없이 5주를 주당 10,000원에 산 뒤 2주를 10,500원에 팔면 현금은 100,000 − 50,000 + 21,000 = 71,000원, 보유량은 3주다. q1~q4에서 단가·수량·매매 방향·체결량을 구별하며 q5는 90,000 − 24,000 = 66,000원과 2주다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L29) | [14](review/claude-1-1.json) | [11](review/codex-1-1.json) | 재검토 | Codex 중대 오류 지적<br>판정 불일치<br>**Claude** 현재가의 뜻을 몰라도 '지금'과 '현재'를 연결하거나 상단의 10,000원과 같은 값을 찾으면 맞힌다. 예시 자료와 실습 계좌의 종목명과 가격이 같아 '내 계좌와 관계없다'는 안내도 흐려진다.<br>**Codex** 현재가의 의미를 모르는 학습자도 상단 10,000원과 같은 칸을 선택할 수 있다. 월요일의 전일 종가는 통상 직전 금요일의 종가이므로 ‘어제’라는 설명도 일반화하기 어렵다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L82) | [12](review/claude-1-1.json) | [14](review/codex-1-1.json) | 재검토 | Claude 중대 오류 지적<br>판정 불일치<br>**Claude** 주문금액의 뜻을 모르는 학습자도 '가격은 그대로'라는 문구와 '가격도 바뀌니까요'라는 선택지가 모순됨을 보고 맞힌다. 정답률이 높아도 개념 이해의 근거가 되지 않는다.<br>**Codex** 주문금액 산식을 모르는 학습자도 ‘그대로 두고’와 ‘바뀌니까요’의 문장 차이로 정답을 고를 수 있다. 카드에 50,000원이 표시된다고 오인할 가능성도 있다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L126) | [안내·주문](review/claude-1-1.json) | [안내·주문](review/codex-1-1.json) | 참고 | **Claude** 학습자가 s2 예시를 따라 지정가 10,000원으로 주문하면 허용 답안과 달라 오답이 된다. 오답 안내 '가격을 지정하는지 확인하세요'만으로는 시장가가 가격을 정하지 않는 주문임을 알기 어렵다.<br>**Codex** ‘비용 없이 현재가에 모두 체결됩니다’가 실제 시장가 주문의 일반적인 체결 보장으로 이해될 수 있다. 지정가 예시에서 시장가 실습으로 넘어갈 때 두 방식의 차이도 설명되지 않는다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L162) | [16](review/claude-1-1.json) | [19](review/codex-1-1.json) | 재검토 | 판정 불일치<br>**Claude** 매도의 뜻을 몰라도 '남기려면'과 '줄인다'의 의미만 연결하면 맞힌다. 용어 이해와 문장 이해를 구분하지 못한다.<br>**Codex** ‘3주만 남기려면’이라는 표현 자체가 감소 방향을 암시한다. 보유량과 목표를 실제로 비교하지 않아도 ‘줄인다’를 고를 수 있다. |
| [s5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L198) | [17](review/claude-1-1.json) | [16](review/codex-1-1.json) | 재검토 | 판정 불일치<br>**Claude** 유지 근거는 3주와 5주 오답이 실제 입력 실수를 잘 대표한다는 점이다. 다만 스스로 차이를 떠올리지 못해도 이유가 가장 자세한 2주 선택지를 읽고 맞힐 수 있다.<br>**Codex** 5주와 3주의 역할을 이해하지 못해도 가장 상세한 풀이가 붙은 2주를 선택할 수 있다. 다만 3주와 5주는 유지할 가치가 높은 오답이다. |
| [s6](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L238) | [안내·주문](review/claude-1-1.json) | [안내·주문](review/codex-1-1.json) | 재검토 | Codex 중대 오류 지적<br>**Claude** 이 해설을 읽은 학습자는 s7에서 잔고를 해석하지 않고 '체결 대금이 들어오고'라는 선택지를 바로 고를 수 있다.<br>**Codex** ‘2주를 10,500원에 매도해 21,000원이 들어왔어요. 3주가 남았어요’라는 해설이 바로 다음 s7에서 묻는 현금 증가와 보유량 감소의 원인을 직접 공개한다. |
| [s7](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L274) | [13](review/claude-1-1.json) | [13](review/codex-1-1.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 잔고를 보지 않고 s6 해설만 기억해도 맞힌다. 반대로 이전 잔고를 잊은 학습자는 화면만으로 현금이 얼마나 변했는지 확인할 수 없다.<br>**Codex** 현재 잔고 71,000원·3주만으로는 이전 잔고나 변화의 크기를 복원할 수 없다. 반대로 s6 해설을 기억한 학습자는 잔고를 읽지 않고도 정답을 고를 수 있다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L318) | [14](review/claude-1-1.json) | [13](review/codex-1-1.json) | 재검토 | Codex 중대 오류 지적<br>**Claude** 평가액을 이해하지 못해도 지문의 '현재가' 옆 숫자를 고르면 맞힌다. 4원과 40,000원은 거의 선택되지 않아 실질적으로 두 개 중 하나를 고르는 문항이다.<br>**Codex** 4주 평가액을 이해하지 못해도 현재가 옆 숫자를 복사하면 맞힌다. 40,000원은 어떤 개념을 혼동했는지 진단하기 어렵다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L343) | [15](review/claude-1-1.json) | [14](review/codex-1-1.json) | 재검토 | Codex 중대 오류 지적<br>**Claude** 주문을 이해하지 못해도 '주'가 붙은 숫자를 찾으면 맞힌다. s5에서 연습한 목표 보유량과 주문 수량의 구분은 확인하지 못한다.<br>**Codex** 단위를 찾는 능력만으로 통과할 수 있다. 실습의 핵심인 목표 보유량과 주문 수량의 차이를 퀴즈에서 확인할 기회를 놓친다. |
| [q3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L368) | [15](review/claude-1-1.json) | [16](review/codex-1-1.json) | 수정 | **Claude** 매수라는 단어의 뜻만 알면 끝난다. 주문을 냈다는 것과 체결되어 보유하게 된 것의 차이는 확인하지 못한다.<br>**Codex** ‘취소’ 보기를 두 개 제거하면 사실상 매수와 매도 중 고르는 문제가 된다. 주문을 넣기만 하면 주식을 보유한다는 오개념을 구별하기 어렵다. |
| [q4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L393) | [17](review/claude-1-1.json) | [18](review/codex-1-1.json) | 유지 | **Claude** 유지 근거는 세 오답이 서로 다른 오개념을 가려낸다는 점이다. 다만 접수와 체결을 배우지 않은 학습자는 '전부'와 '전량'을 짝지어 맞힐 수 있다.<br>**Codex** 수업에서 모든 주문이 전량 체결되므로 초보자는 ‘접수’와 ‘체결’을 같은 뜻으로 배울 수 있다. 정답 자체는 유일하지만 수업 밖의 용어 이해에 일부 의존한다. |
| [q5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-1.json#L418) | [19](review/claude-1-1.json) | [20](review/codex-1-1.json) | 유지 | **Claude** 유지 근거는 현금만 맞거나 보유량만 맞은 학습자를 a와 d가 구별한다는 점이다. 계산 비중은 있지만 두 변화를 함께 적용해야 한다.<br>**Codex** 현금만 계산하면 66,000원·0주를, 보유량만 확인하면 90,000원·2주를 고를 수 있어 두 항목을 함께 이해하는지 확인하기 좋다. |

## 1-2 오늘 주가가 5% 올랐다는 의미

가상 시세와 계좌로 연습합니다. 같은 시세표를 보는 두 사람에게 등락률이 어떤 의미인지 살펴보세요.

원자료 대조　s1·s2는 기준가격 조정이 없는 동일 종목의 동일 시점 시세다. (10,500 − 10,000) ÷ 10,000 = +5%이고 두 사람의 매입가는 시세 등락률에 영향을 주지 않는다. q1은 두 사람 모두 9,600원이다. q2는 전일 종가 12,000원에서 600원 내린 −5%로, 매입가 11,000원 대비로는 상승이다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-2.json#L26) | [11](review/claude-1-2.json) | [12](review/codex-1-2.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 개념을 몰라도 표의 '등락률'과 같은 단어가 든 선택지를 고르면 맞는다. 표의 두 행은 완전히 같고 가람·나래 이름도 없어, 두 사람의 차이는 지시문에서만 확인된다. 지시문은 '+5%', 화면은 '5%'로 표기도 다르다.<br>**Codex** 학습자가 '등락률'이라는 글자만 찾아 정답을 맞혀도 나래가 11,000원에 사서 현재 10,500원에 평가되는 상황을 이익으로 오해할 수 있다. 내 가상 계좌의 총수익률 0%는 두 예시 인물의 손익을 판단하는 자료가 아니다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-2.json#L75) | [10](review/claude-1-2.json) | [13](review/codex-1-2.json) | 재검토 | 판정 불일치<br>**Claude** 앞 단계 숫자를 기억해 (9,000+11,000)÷2=10,000원을 계산한 학습자는 평균 선택지에서도 +5%를 얻는다. 계산으로 검증하려는 학습자가 오히려 오답을 고를 수 있다. 지시문은 '두 사람', 선택지는 '두 회원'으로 호칭도 다르다.<br>**Codex** 가람과 나래의 매입가 평균은 (9,000원+11,000원)÷2=10,000원이다. 잘못된 평균 기준으로 계산해도 (10,500원−10,000원)÷10,000원=5%가 나온다. 금융 개념상 정답은 하나지만 현재 사례의 수치만으로는 해당 오개념을 반박할 수 없다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-2.json#L136) | [10](review/claude-1-2.json) | [13](review/codex-1-2.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>판정 불일치<br>**Claude** 현재가의 의미를 몰라도 '현재가는 9,600원'이라는 문장만 찾으면 맞는다. 따라서 정답을 맞혀도 개념을 이해했다고 볼 수 없다.<br>**Codex** 현재가와 매입가의 차이를 이해하지 못한 학습자도 문제에 적힌 '현재가 9,600원'과 동일한 선택지를 찾아 통과할 수 있다. 2문항을 모두 맞혀야 하는 퀴즈에서 한 문항의 변별력이 낮아진다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-1-2.json#L161) | [14](review/claude-1-2.json) | [18](review/codex-1-2.json) | 재검토 | 판정 불일치<br>**Claude** 유지할 가치가 있는 문항이다. 매입가 11,000원보다 현재가가 400원 높은데도 −5%가 표시되어, 등락률을 내 수익률로 읽는 오개념을 반박한다. 다만 부호만 보아도 11,000원은 제외되고, 11,400원과 평균은 쉽게 지워져 실제 경쟁 선택지가 적다.<br>**Codex** 현재 문항은 출발 가격을 정확히 구별하지만, '시세가 −5%이므로 나도 손실'이라고 믿는 학습자도 12,000원을 선택할 수 있다. 시장 하락과 개인 이익이 동시에 발생하는 좋은 사례를 충분히 활용하지 못한다. |

## 2-1 원하는 가격에 살까, 지금 바로 살까?

가상 시세와 계좌로 연습합니다. 호가창을 보고 주문 방식과 체결 범위를 정해 보세요.

원자료 대조　호가가 변하지 않는 접속매매로 읽으면 s1·s2의 매수자는 최저 매도 10,000원, 매도자는 최고 매수 9,950원을 먼저 만난다. s3의 시장가는 가격을 지정하지 않는다. s4의 가상 주문과 달리 s5 별도 호가창에서는 10,050원이 매수 상한 밖이므로 10,000원 5주만 즉시 체결 가능하다. q1은 8,010원, q2는 매수 상한 8,500원이다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-1.json#L26) | [14](review/claude-2-1.json) | [16](review/codex-2-1.json) | 수정 | **Claude** 학습자가 '현재가 10,000원에 산다'고 잘못 이해해도 정답이 된다. 현재가와 최우선 매도호가가 같아 이 오개념을 걸러내지 못한다.<br>**Codex** 현재가와 즉시 매수 가격이 항상 같다고 믿는 학습자도 정답을 고를 수 있다. 매도 10,000원이 화면의 두 번째 행에 있어 단순히 첫 행을 고르는 오류는 구별할 수 있다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-1.json#L107) | [16](review/claude-2-1.json) | [19](review/codex-2-1.json) | 재검토 | 판정 불일치<br>**Claude** s1의 '낮은 가격 먼저'를 외운 학습자는 9,900원을 고르게 되므로 반대 방향을 확인하는 문항으로 유지할 가치가 있다. 다만 표가 같아 s1의 답이 후보를 줄여 준다.<br>**Codex** 실습 계좌의 '보유한 주식이 없습니다'를 실제 매도 가능 여부로 해석할 여지는 있으나 예시 자료의 독립성을 명시한 안내가 있어 정답 판정에는 문제가 없다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-1.json#L188) | [8](review/claude-2-1.json) | [14](review/codex-2-1.json) | 재검토 | Claude 중대 오류 지적<br>판정 불일치<br>**Claude** 시장가를 전혀 모르는 학습자도 '정하지 않고'와 '정해요'의 반대 표현만 보고 맞힌다. 정답을 맞혀도 체결을 우선할 때 감수할 가격 변동을 이해했다고 볼 수 없다.<br>**Codex** 시장가로 주문하면 현재가 10,000원에 원하는 수량을 모두 살 수 있다고 오해하는 학습자도 정답을 고를 수 있다. 또한 가격을 지정해도 즉시 거래될 수 있다는 사실은 확인하지 못한다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-1.json#L253) | [안내·주문](review/claude-2-1.json) | [안내·주문](review/codex-2-1.json) | 참고 | **Claude** 해설의 '실습 현재가와 같아 3주 모두 체결됐어요'는 지정가를 현재가와 같게 내면 항상 전량 체결된다는 오해를 줄 수 있다. 실제 체결은 상한 이내의 매도 잔량과 먼저 접수된 주문에 따라 달라지며, 바로 다음 s5의 부분 체결과도 어긋나 보인다.<br>**Codex** 다음 화면에서 보유 3주, 매입금액 30,000원, 현금 70,000원으로 실습 결과는 확인된다. 다만 현재가가 10,000원이어도 최저 매도호가가 10,050원이면 실제 10,000원 지정가 매수는 즉시 체결되지 않는다. 제출 직전에는 내 주문에 대응하는 매도 잔량이 표시되지 않는다. |
| [s5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-1.json#L294) | [18](review/claude-2-1.json) | [18](review/codex-2-1.json) | 유지 | **Claude** 수업에서 판단의 질이 가장 높은 문항이므로 유지할 근거가 충분하다. 다만 선택지마다 이유가 붙어 있어, 스스로 계산하지 않고 가장 그럴듯한 설명을 골라 맞힐 수 있다.<br>**Codex** 앞선 예시 잔량 8주에서 내 계좌 매수 3주를 차감했다고 생각해도 5주를 고르게 된다. 또한 상한과 같은 가격의 잔량 하나만 읽는 방식으로도 풀 수 있어 상한보다 낮은 가격의 물량까지 포함하는지 확인하기 어렵다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-1.json#L357) | [15](review/claude-2-1.json) | [17](review/codex-2-1.json) | 재검토 | 판정 불일치<br>**Claude** '낮은 숫자가 답'이라고만 외운 학습자도 통과한다. 이 학습자는 바로 팔 때도 낮은 매수호가를 고를 수 있지만 현재 퀴즈는 그 오류를 발견하지 못한다.<br>**Codex** 매도호가만 제시되므로 매수호가와 매도호가가 섞인 실제 호가창에서 어느 쪽을 봐야 하는지 모르는 학습자도 맞힐 수 있다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-1.json#L382) | [15](review/claude-2-1.json) | [17](review/codex-2-1.json) | 재검토 | 판정 불일치<br>**Claude** 지정가와 같은 숫자를 찾는 방법만으로 맞힐 수 있다. 이 학습자는 8,500원 지정가 매수가 8,480원 매도 물량과도 체결된다는 점이나 물량이 부족하면 일부가 대기한다는 점을 모를 수 있다.<br>**Codex** 지정가를 반드시 그 가격에 체결되는 주문으로 오해하거나 시장가도 현재가에 전량 체결된다고 생각해도 숫자와 주문 방향을 맞춰 정답을 찾을 수 있다. 이 문항과 q1만으로 통과하면 부분 체결 이해 여부가 확인되지 않는다. |

## 2-2 주문했는데 주식이 안 보여요

가상 시세와 계좌로 연습합니다. 주문이 들어간 시각과 실제로 주식을 받은 시각을 비교하세요.

원자료 대조　10주 주문의 체결 기준 잔고는 09:10의 0주에서 09:11의 4주로 늘고 잔량은 10 − 4 = 6주다. s3에서 10:06 주문은 체결이 없어 보유량이 그대로다. q1에서 12주 중 7주 체결 시 미체결은 5주다. 화면의 보유량은 체결 기준이며 결제 완료 시점은 별도로 구분한다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-2.json#L25) | [12](review/claude-2-2.json) | [11](review/codex-2-2.json) | 재검토 | Codex 중대 오류 지적<br>**Claude** 표만 보면 09:10과 09:11에 10주씩 두 번 주문한 것으로 읽을 수 있다. 지시문의 '같은 매수 주문의 두 시점'이 이를 바로잡아 정답은 유지되지만 열 이름과 충돌한다. 또 체결의 뜻을 몰라도 지시문의 4주만으로 10주 선택지를 지울 수 있다.<br>**Codex** 09:10에 접수한 주문이 09:11에 일부 체결되더라도 최초 주문 시각은 09:10이다. 현재 표는 09:11에 별도의 10주 주문을 다시 낸 것으로 읽힐 수 있다. 또한 관찰 시각만으로 정확한 체결 시각까지 확정할 수 없다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-2.json#L80) | [11](review/claude-2-2.json) | [10](review/codex-2-2.json) | 재검토 | Codex 중대 오류 지적<br>**Claude** '체결을 기다리는'과 '미체결'의 낱말이 비슷하다는 점만으로 맞힐 수 있어, 6주가 아직 내 주식이 아니라는 점을 이해했는지는 확인되지 않는다. 시점과 칸을 함께 구별하는 네 개의 선택 칸 구성은 유지할 가치가 있다.<br>**Codex** 학습자가 미체결 수량이 보유량에 포함된다고 잘못 이해해도 ‘아직 체결을 기다리는’과 ‘미체결’을 연결하면 정답을 고를 수 있다. 표의 시각 표기도 같은 주문이 두 번 접수됐다는 오해를 강화한다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-2.json#L147) | [14](review/claude-2-2.json) | [18](review/codex-2-2.json) | 재검토 | 판정 불일치<br>**Claude** 표를 보지 않아도 '아직 체결된 주식이 없어요'라는 선택지 문구만으로 보유량이 그대로인 쪽을 추론할 수 있다. 또 '서로 다른 종목'이라고 하면서 표에 종목명이 없어 두 행을 앞 단계처럼 한 주문의 두 시점으로 오독할 여지가 있다.<br>**Codex** ‘아직 체결된 주식이 없어요’라는 선택지만 읽고 정답을 고를 수 있어 표에서 체결 0주와 미체결 0주를 직접 구별했는지 확인하기 어렵다. 예시 자료와 무관한 내 계좌의 ‘보유한 주식이 없습니다’는 두 주문의 판정 근거가 아니다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-2.json#L206) | [17](review/claude-2-2.json) | [18](review/codex-2-2.json) | 유지 | **Claude** 기존 보유가 항상 0주라서 '체결 수량이 곧 보유량'이라고 외워도 맞힌다. 이미 3주가 있는 상태에서 7주가 체결되면 보유량은 7주가 아니라 10주이므로 이 암기는 실제 화면에서 틀린다.<br>**Codex** ‘보유량은 항상 체결 수량과 같다’고 잘못 일반화한 학습자도 통과한다. 기존 보유량이 3주라면 같은 주문의 체결 후 보유량은 10주다. 또한 미체결 5주가 계속 대기하려면 주문이 유효해야 한다. |

## 2-3 잘못 넣은 주문은 어떻게 할까?

가상 시세와 계좌로 연습합니다. 정정과 취소를 결정하기 전에 남은 주문을 다시 확인하세요.

원자료 대조　s1의 9,800원에서 9,850원으로 가격을 바꾸는 정정은 호가 단위에 맞는다. s2는 10:01의 누적 체결 6주를 빼면 최대 4주, q1은 8 − 5 = 3주만 정정 가능하다. 이는 그 시점의 최대치다. 거래소에 요청이 도달하기 전 추가로 체결되면 실제 처리량은 줄 수 있다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-3.json#L25) | [9](review/claude-2-3.json) | [13](review/codex-2-3.json) | 재검토 | Claude 중대 오류 지적<br>판정 불일치<br>**Claude** 정정의 뜻이나 미체결의 의미를 몰라도 '가격만 바꾸려'와 '가격을 정정'을 짝지어 맞힐 수 있다. 또한 '기존 주문을 두고 새로 주문'하면 두 주문이 모두 체결되어 최대 20주를 살 수 있는데, 이 핵심 위험을 해설에서 다루지 않는다.<br>**Codex** 정정의 의미를 모르는 학습자도 '가격'이 들어간 선택지를 고를 수 있다. 기존 10주를 둔 채 10주를 추가 주문하면 두 주문이 모두 체결될 경우 최대 20주를 매수할 수 있다는 차이를 확인하지 못한다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-3.json#L73) | [12](review/claude-2-3.json) | [14](review/codex-2-3.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>판정 불일치<br>**Claude** 표만 보면 10:00과 10:01에 10주씩 낸 두 주문으로 읽고 미체결을 6+4=10주로 합칠 수 있다. 반대로 표를 읽지 않아도 '지금'과 '최신 잔량'을 연결하면 맞힐 수 있다. 또 10:00의 미체결 6주와 10:01의 체결 6주가 같은 숫자여서, 6주를 고른 이유가 이전 행을 본 것인지 체결 열을 본 것인지 구별하기 어렵다.<br>**Codex** 학습자가 미체결 수량의 의미를 몰라도 '확인 직전'과 '최신 잔량 4주 전부 취소'를 연결할 수 있다. 또한 동일 주문의 주문 시각이 10:00에서 10:01로 바뀌는 표시는 실제 주문 시각과 상태 조회 시각을 혼동시킨다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-3.json#L136) | [12](review/claude-2-3.json) | [16](review/codex-2-3.json) | 재검토 | 판정 불일치<br>**Claude** 답은 3주로 명확해 오채점 위험은 낮다. 다만 정정과 취소의 차이를 몰라도 뺄셈이나 '미체결'이라는 표현만으로 통과할 수 있다. 문항에 매수라는 조건이 없는데 선택지가 '이미 산 5주'라고 표현하는 점도 다듬어야 한다.<br>**Codex** 정정과 취소의 차이를 이해하지 못해도 8−5를 계산해 통과할 수 있다. 퀴즈가 한 문항이고 통과 기준이 1점이어서 이 결과만으로 주문 처리 판단 능력을 확인하기 어렵다. |

## 2-4 10주 있는데 왜 5주를 못 팔까?

가상 시세와 계좌로 연습합니다. 보유 주식 중 다른 매도 주문에 묶인 수량을 찾아보세요.

원자료 대조　s1~s3에서 보유 10주 중 6주를 11,000원 매도 주문에 예약하면 새로 팔 수 있는 수량은 4주다. s4에서 실습 현재가로 4주가 체결되면 매도대금은 41,200원이다. s5·s6은 보유 6주와 추가 가능 0주를 구별한다. q1은 15 − 9 = 6주만 추가로 팔 수 있다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-4.json#L26) | [안내·주문](review/claude-2-4.json) | [안내·주문](review/codex-2-4.json) | 참고 | **Claude** 앞 수업을 듣지 않은 학습자는 '시장가'를 화면의 현재가를 직접 입력하는 방식으로 오해할 수 있다. 매수 금액 100,000원과 남은 현금 50,000원은 서로 일치한다.<br>**Codex** ‘현재가 10,000원에 … 시장가로 매수’라는 표현은 실제 시장에서도 시장가 주문의 체결 가격이 현재가로 보장된다는 오해를 유발할 수 있다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-4.json#L62) | [안내·주문](review/claude-2-4.json) | [안내·주문](review/codex-2-4.json) | 참고 | **Claude** 학습자가 주문을 낸 순간 6주가 팔렸다고 오해할 수 있다. 실제 화면에서는 보유 10주가 그대로이고 매도 대기만 6주가 된다.<br>**Codex** ‘지정가 11,000원에 미치지 않아’만으로 설명하면 현재가만으로 실제 주문의 체결 여부를 확정할 수 있다고 오해할 수 있다. 매도 대기 중에도 해당 주식을 보유한다는 설명도 빠져 있다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-4.json#L103) | [14](review/claude-2-4.json) | [15](review/codex-2-4.json) | 수정 | **Claude** 원리를 몰라도 소개 문구와 정답에 함께 나오는 '묶인'을 보고 고를 수 있다. 다만 화면이 거절 이유를 문장으로 직접 말하지는 않으므로 정답 누출로 단정하지는 않는다.<br>**Codex** 학습자가 미체결 주문의 의미를 이해하지 못해도 ‘매도 가능 4주’와 5주만 비교한 뒤 현금과 시장가 관련 보기를 제거해 맞힐 수 있다. 다만 화면에 거절 사유가 직접 적혀 있지는 않다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-4.json#L143) | [안내·주문](review/claude-2-4.json) | [안내·주문](review/codex-2-4.json) | 참고 | **Claude** 해설이 현금 증가만 다루어, 체결된 4주는 보유량에서 빠지고 대기 6주는 남는다는 핵심 대비가 드러나지 않는다. 실제 거래에서는 수수료와 세금이 빠지고 시장가 체결가도 달라질 수 있다.<br>**Codex** ‘현금이 41,200원 늘었어요’는 10,300원 × 4주와 일치하지만 현금 증가만 강조하면 기존 6주 주문이 어떻게 유지되는지 놓칠 수 있다. 실제 거래의 비용과 결제 조건도 가상 계좌와 다를 수 있다. |
| [s5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-4.json#L179) | [10](review/claude-2-4.json) | [12](review/codex-2-4.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** '매도 대기 6주'를 보유량으로 잘못 읽은 학습자도 6을 입력해 통과한다. 개념을 이해한 학습자와 다른 칸을 읽은 학습자를 구별할 수 없다.<br>**Codex** ‘보유량은 항상 매도 대기량과 같다’고 잘못 이해한 학습자도 6주를 입력해 통과한다. ‘보유 수량 6주’가 두 곳에 직접 노출되는 문제도 있다. |
| [s6](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-4.json#L206) | [11](review/claude-2-4.json) | [13](review/codex-2-4.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>판정 불일치<br>**Claude** 대기 주문의 의미를 몰라도 질문의 '새 매도 주문에 쓸 수 있는'과 표의 '매도 가능'을 짝지어 0을 입력할 수 있다.<br>**Codex** 매도 가능 열의 0주를 복사한 학습자와 중복 주문 제한을 이해한 학습자를 구별할 수 없다. s5에서 보유 6주를 확인한 직후여서 두 수량의 관계를 반복 확인하는 데 그친다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-4.json#L241) | [16](review/claude-2-4.json) | [16](review/codex-2-4.json) | 수정 | **Claude** 학습자가 직접 계산하지 않아도 질문의 '매도 대기'와 a의 '대기 물량'을 연결하고 나머지 비현실적인 선택지를 지워 맞힐 수 있다. 정답은 하나이고 수치 오류는 없다.<br>**Codex** 정답 보기만 구체적인 수량 관계를 제시하고 나머지 보기의 설득력이 약하다. 한 문항만 맞히면 통과하므로 ‘대기 물량을 빼면’이라는 표현을 기억하는 것만으로도 통과할 가능성이 있다. 신규 주문 7주 가운데 특정 1주가 실제 예약됐다는 오해도 생길 수 있다. |

## 2-5 주문가격을 잘못 입력했어요

가상 시세와 계좌로 연습합니다. 전송 직전 주문서를 확인하고 호가창과 체결 내역을 차례로 읽으세요.

원자료 대조　s1의 의도는 11,000원이고 입력값은 10,100원이다. s2에서 기존 매수 10,500원에 100주가 있으므로 10주를 먼저 들어온 가격인 10,500원에 판다. 매입단가 10,800원과 비용 0원을 가정하면 손익은 −3,000원이다. s3의 취소 가능 잔량은 0주다. q1은 전송 전 12,400원으로 수정, q2는 선행 매도 9,900원에 체결, q3은 3주만 취소 가능하다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-5.json#L26) | [14](review/claude-2-5.json) | [16](review/codex-2-5.json) | 수정 | **Claude** 지정가 매도가 최저 허용 가격임을 모르는 학습자도 '11,000과 10,100이 다르다'는 이유만으로 맞힌다. 정답이 이해를 보장하지 않는다.<br>**Codex** 선택 항목의 '지정가'가 화면의 주문 방식인 '지정가'와 같은 표현이어서 가격 칸을 의도하고도 주문 방식 칸을 선택할 수 있다. 또한 숫자가 다른 곳만 찾아도 통과한다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-5.json#L86) | [12](review/claude-2-5.json) | [12](review/codex-2-5.json) | 교체 | **Claude** 규칙을 모르는 학습자도 지시문과 정답에 반복된 '먼저'라는 말, 또는 호가창에 유일하게 보이는 10,500원을 보고 맞힐 수 있다.<br>**Codex** 현재가가 10,500원이어서 '항상 현재가에 체결된다'고 믿는 학습자도 정답을 맞힌다. 또한 매도 지정가의 의미를 모르면 먼저 접수된 주문이면 가격 조건과 상관없이 체결된다고 오해할 수 있다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-5.json#L130) | [11](review/claude-2-5.json) | [11](review/codex-2-5.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 취소의 의미를 몰라도 표의 마지막 칸 '0주'를 읽고 0을 입력하면 정답이다.<br>**Codex** 취소 원칙을 몰라도 표에서 유일한 0주를 복사해 통과한다. 앞 단계 해설까지 읽었다면 주문 내역을 확인하지 않고도 답할 수 있다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-5.json#L173) | [11](review/claude-2-5.json) | [14](review/codex-2-5.json) | 재검토 | Claude 중대 오류 지적<br>판정 불일치<br>**Claude** 주문 지식이 없어도 지문의 12,400원과 같은 숫자가 든 유일한 선택지를 고르면 맞는다.<br>**Codex** 정답 선택지만 12,400원을 반복하므로 시장가와 지정가의 차이나 오입력의 위험을 이해하지 않아도 정답을 찾을 수 있다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-5.json#L198) | [18](review/claude-2-5.json) | [19](review/codex-2-5.json) | 유지 | **Claude** 유지 근거는 주문 방향을 뒤집어 s2의 답을 외운 것만으로는 풀기 어렵고 오답 세 개가 서로 다른 오해를 가려낸다는 점이다. 다만 s2에서 '먼저'가 정답이었음을 기억하면 수식어만 보고 고를 수 있다.<br>**Codex** 먼저 대기한 주문을 선택하는 요령만으로도 맞힐 수 있다. 신규 매수 가격이 9,800원이라면 9,900원 매도가 먼저 대기해도 체결되지 않는다는 경계 사례가 필요하다. |
| [q3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-5.json#L223) | [16](review/claude-2-5.json) | [14](review/codex-2-5.json) | 재검토 | Codex 중대 오류 지적<br>**Claude** 남은 3주가 이미 취소됐거나 장 마감으로 효력이 끝났다면 지금 취소할 수 있는 수량은 0주다. '지금'의 주문 상태를 밝히지 않아 이런 반례가 남는다.<br>**Codex** 15주 중 12주가 체결된 뒤 나머지 3주가 이미 취소된 주문도 원문의 조건을 만족한다. 이 경우 선택지 0주가 성립한다. |

## 3-1 돈은 있는데 왜 주문이 안 될까?

가상 시세와 계좌로 연습합니다. 증거금률은 100%이고 거래 비용은 없어요. 현금과 주문가능금액을 비교하세요.

원자료 대조　증거금률 100%, 거래 비용 0원인 가상 계좌다. a·b의 9,500 × 4 = 38,000원 예약 후 주문 가능액은 62,000원이다. c에서 60,000원을 사용하면 현금은 40,000원이고 추가 주문 한도는 2,000원이다. d는 별도 예시에서만 38,000원을 해제한다. q1은 체결 후 56,000원·3주, q2는 14,000원 예약이다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [a](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-1.json#L26) | [안내·주문](review/claude-3-1.json) | [안내·주문](review/codex-3-1.json) | 참고 | **Claude** 해설의 '매수 상한'이 지시문의 '지정가 9,500원'과 같은 뜻이라는 연결이 없어 초보자는 왜 대기하는지 놓칠 수 있다. 또 '4주가 대기 중이에요'라는 해설이 b의 오답 '4주를 이미 샀어요'를 미리 지운다.<br>**Codex** ‘현재가가 매수 상한보다 높아서’라는 해설만으로는 지정가 매수의 의미를 처음 접하는 학습자가 주문 대기 이유를 이해하기 어렵다. 실제 시장에서도 현재가만으로 체결 여부가 확정된다고 오해할 수 있다. |
| [b](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-1.json#L67) | [12](review/claude-3-1.json) | [10](review/codex-3-1.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 예약의 개념을 몰라도 화면에서 38,000원을 찾아 '주문 대기 현금'이라는 이름과 비슷한 선택지를 고르면 맞는다. 두 오답도 지문과 a의 조건이 각각 부정한다.<br>**Codex** 예약 원리를 이해하지 못해도 ‘주문 대기 현금’이라는 항목명만 보고 정답을 고를 수 있다. 현금 100,000원을 근거로 새 주문에 70,000원을 써도 된다고 생각하는 학습자도 통과한다. |
| [c](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-1.json#L107) | [안내·주문](review/claude-3-1.json) | [안내·주문](review/codex-3-1.json) | 참고 | **Claude** 해설이 '현금은 40,000원', '예약액을 빼면 2,000원'이라고 계산 결과를 모두 말해 학습자가 전후 변화를 직접 확인할 기회가 없다. 이 수치는 d의 첫 행과도 같아 별도 계좌라는 예시를 내 계좌로 오해하기 쉽다.<br>**Codex** 시장가 주문을 처음 접하는 학습자에게 가격 지정 여부와 체결 가격 결정 규칙이 설명되지 않는다. 해설의 ‘현금은 40,000원’, ‘2,000원을 쓸 수 있어요’가 d의 예시 첫 행과 일치해 다음 비교의 일부를 미리 제공한다. |
| [d](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-1.json#L143) | [10](review/claude-3-1.json) | [13](review/codex-3-1.json) | 재검토 | Claude 중대 오류 지적<br>판정 불일치<br>**Claude** 표를 보지 않아도 지문의 '취소'와 선택지의 '취소된'을 맞추면 정답이다. 또 화면 상단은 '가상전자', 예시 표는 'AAA'로 표시되고 수치는 내 계좌와 같아 별도 계좌라는 설명이 혼란스럽다.<br>**Codex** 취소하면 현금이 새로 입금된다고 믿는 학습자도 질문에 명시된 ‘현금은 그대로’로 오답을 제거할 수 있다. 예시 첫 행과 내 계좌가 같아 예시의 취소가 내 계좌에도 적용된다고 혼동할 여지도 있다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-1.json#L212) | [17](review/claude-3-1.json) | [20](review/codex-3-1.json) | 유지 | **Claude** 실제 증권 계좌를 아는 학습자는 체결 당일 예수금이 아직 80,000원으로 보일 수 있다는 이유로 d '80,000원·0주 → 80,000원·3주'를 고를 수 있다. c의 체결 결과로 수업 규칙을 짐작할 수 있어 치명적 오류로 보지는 않지만, 전제를 문항에 써야 한다.<br>**Codex** 예약액을 이미 지출한 금액으로 보는 학습자는 a를 선택하고, 주문 접수와 체결을 혼동하는 학습자는 c를 선택한다. 계산 결과가 같아도 개념 이해에 따라 선택이 달라지는 구조를 유지할 가치가 있다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-1.json#L237) | [13](review/claude-3-1.json) | [12](review/codex-3-1.json) | 재검토 | 판정 불일치<br>**Claude** 개념을 몰라도 매수 상황과 무관한 세 선택지를 지우면 정답이 남는다. 맞혀도 현금은 충분해 보이지만 주문이 안 되는 상황을 판단할 수 있는지는 확인되지 않는다.<br>**Codex** ‘매수 대기’와 ‘예약’의 단어 관계만 기억해도 맞힐 수 있다. 현금 30,000원 중 14,000원이 예약된 상태에서 21,000원짜리 새 주문을 낼 수 있다고 잘못 판단하는 학습자도 퀴즈를 통과할 수 있다. |

## 3-2 더 비싸게 팔았는데 왜 손해일까?

가상 시세와 계좌로 연습합니다. 정산서의 수수료와 세율은 학습용 가정입니다.

원자료 대조　s1의 수수료는 150 × 2 = 300원이다. s2의 학습용 세금은 매도대금 1,001,000 × 0.002 = 2,002원이다. s3은 100주 × 10원 차익에서 두 비용을 빼므로 −1,302원이다. q1은 2,000 − 400 − 800 = 800원이다. 주당 매도가 10,010원은 호가 단위에 맞으며 0.2%는 이 예시에만 쓰는 가정이다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-2.json#L26) | [10](review/claude-3-2.json) | [10](review/codex-3-2.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 수수료의 뜻을 전혀 모르는 학습자도 '수수료'라는 글자만 맞춰 300원 칸을 고를 수 있다. 정답이 이해의 증거가 되지 않는다.<br>**Codex** 매수 수수료만 발생한다고 잘못 이해한 학습자도 ‘수수료’라는 글자만 보고 option 3을 맞힐 수 있다. 내 계좌의 현금 1,010,000원은 이 예시의 비용 산정 근거가 아니다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-2.json#L86) | [9](review/claude-3-2.json) | [10](review/codex-3-2.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 세금이 차익 1,000원에 붙는다고 오해하는 학습자도 '세금' 칸을 골라 정답 처리된다. 이 경우 세금이 2원이어야 한다는 모순을 알아차릴 기회가 없다.<br>**Codex** 세금을 매매차익 1,000원의 0.2%인 2원으로 오해해도 화면의 ‘세금’을 선택하면 정답이다. 현재가 10,000원이나 내 계좌의 현금 1,010,000원을 예시 매도 대금으로 사용해서도 안 된다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-2.json#L146) | [14](review/claude-3-2.json) | [14](review/codex-3-2.json) | 수정 | **Claude** 표를 보지 않아도 문항과 모순되는 첫 선택지와 비현실적인 셋째 선택지를 지우면 정답이 남는다. 차익과 총비용을 실제로 비교했는지 알 수 없다.<br>**Codex** 현재 사례는 거래세 2,002원만으로도 차익 1,000원을 초과한다. 수수료를 무시하는 학습자도 손실 방향을 맞힐 수 있고, ‘거래세만으로도 차익보다 커요’를 오답으로 추가하면 복수정답이 된다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-2.json#L202) | [14](review/claude-3-2.json) | [16](review/codex-3-2.json) | 수정 | **Claude** '비용은 뺀다'는 문장만 기억하면 2,000원, 400원, 800원을 보지 않고도 a를 고른다. 차익이 큰 거래가 실제로도 더 많이 남는다고 오해하는 학습자를 걸러내지 못한다.<br>**Codex** ‘세금만 빼서’도 단순히 금액이 작아지는 현상 자체는 설명할 수 있다. 실제 정산 방식으로는 틀리지만 질문이 감소 여부에 집중돼 있어 비용을 빠짐없이 반영한 결과를 판단하는 능력은 충분히 검증되지 않는다. 한 문항만 맞히면 통과하는 구성이라 이 한계가 크다. |

## 3-3 금요일에 판 주식, 언제 돈이 들어올까?

가상 시세와 계좌로 연습합니다. 두 달력에서 결제일과 출금 시점을 찾으세요.

원자료 대조　가상 달력에서 12월 11일 금요일 이후 두 번째 영업일을 찾았다. s1·s3의 A는 14일과 15일, s2·s4의 B는 15일과 16일을 센다. 각 출금표의 최초 100,000원 행이 해당 두 번째 날짜와 일치한다. q1은 목요일과 주말을 건너뛰므로 다음 월요일이다. 출금액은 제시된 표의 조건에 한정한다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-3.json#L25) | [15](review/claude-3-3.json) | [18](review/codex-3-3.json) | 재검토 | 판정 불일치<br>**Claude** 정답은 유일하다. 다만 화면에는 '2026-12-15'만 있고 해설은 '화요일'이라고만 하므로, 틀린 학습자는 어느 행이 화요일인지 다시 추론해야 한다.<br>**Codex** 결제의 의미를 몰라도 영업일 두 개를 세면 통과한다. ‘A 계좌는 주말만 휴장’이라는 표현은 계좌마다 시장 휴장일이 달라진다는 오해를 줄 수 있다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-3.json#L114) | [16](review/claude-3-3.json) | [19](review/codex-3-3.json) | 재검토 | 판정 불일치<br>**Claude** s1의 답 12-15를 그대로 고르면 틀리므로 휴장 조건을 읽었는지 가려낸다. 다만 12-15 오답만으로는 휴장 누락인지 당일 포함인지 구분되지 않는다.<br>**Codex** s1의 화요일을 기계적으로 반복하는 학습자를 구별할 수 있다. 다만 달력이 두 번째 영업일인 16일에서 끝나므로 마지막 날짜를 고르는 전략도 통한다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-3.json#L203) | [8](review/claude-3-3.json) | [11](review/codex-3-3.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 결제 규칙을 전혀 몰라도 마지막 열에서 처음 나오는 100,000원을 누르면 정답이다. 반대로 D+2를 달력상 이틀로 읽으면 12-13이 되어, 설명되지 않은 용어가 표와 충돌해 보인다.<br>**Codex** 주문 가능 금액이 11일부터 100,000원인 이유를 이해하지 못해도 지정된 열의 첫 100,000원을 고르면 통과한다. s1의 화요일을 기억하는 것만으로도 같은 답을 고를 수 있다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-3.json#L298) | [7](review/claude-3-3.json) | [11](review/codex-3-3.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 선택 가능한 다섯 칸 중 네 칸이 0원, 한 칸만 100,000원이라 지시문의 휴장 조건을 읽지 않아도 맞힌다.<br>**Codex** ‘유일한 100,000원’ 또는 ‘마지막 칸’을 고르는 전략이 모두 성공한다. 금요일 매도 후 무조건 수요일에 출금한다고 잘못 이해해도 구별할 수 없다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-3.json#L401) | [15](review/claude-3-3.json) | [19](review/codex-3-3.json) | 재검토 | 판정 불일치<br>**Claude** '수요일도 영업일이니 수요일이 첫 번째, 금요일이 두 번째'라는 주장에 문항 문구만으로는 반박하기 어렵다. 앞 실습의 규칙 덕분에 정답은 정해지지만 기준을 명시하는 편이 안전하다.<br>**Codex** 이 문항 하나만 맞히면 통과하므로 주문 가능 금액과 출금 가능 금액을 혼동해도 수업을 이수할 수 있다. |

## 3-4 판 돈으로 다른 주식을 바로 살 수 있을까?

가상 시세와 계좌로 연습합니다. 매도대금의 재사용과 출금 시점을 비교하세요.

원자료 대조　s1은 결제일이 같은 거래에 재사용을 허용한 가상 계좌다. 주문 가능액 100,000원과 즉시 출금액 0원은 다르다. s2의 12월 15일 결제 잔액은 100,000 − 50,000 = 50,000원이다. q1은 은행 송금 한도 20,000원, q2는 80,000 − 30,000 = 50,000원이다. 실제 재매매 한도와 출금 시각은 증권사·계좌 조건을 확인한다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-4.json#L26) | [14](review/claude-3-4.json) | [13](review/codex-3-4.json) | 재검토 | Codex 중대 오류 지적<br>**Claude** 결제 구조를 몰라도 '매수=주문'이라는 낱말 연결만으로 맞힐 수 있다. 또한 별개인 내 가상 계좌의 주문 가능액도 100,000원이어서, 예시 자료가 아닌 계좌 화면을 보고 답해도 구별되지 않는다.<br>**Codex** 결제일의 의미를 모르는 학습자도 ‘바로 재사용’이라는 문구와 유일한 양수인 100,000원을 보고 맞힐 수 있다. 내 가상 계좌의 주문 가능액도 우연히 100,000원이어서 자료를 잘못 참조해도 오류가 드러나지 않는다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-4.json#L73) | [13](review/claude-3-4.json) | [15](review/codex-3-4.json) | 수정 | **Claude** 재매수액과 출금 가능액이 모두 50,000원이다. '재매수한 금액만큼 출금할 수 있다'고 잘못 이해한 학습자도 정답을 고를 수 있어 오개념이 드러나지 않는다.<br>**Codex** 재매수에 지급한 금액이 곧 출금 가능 금액이라고 잘못 이해해도 두 금액이 모두 50,000원이어서 오개념이 드러나지 않는다. 12월 15일이 결제일인 이유도 화면만으로는 학습하기 어렵다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-4.json#L128) | [13](review/claude-3-4.json) | [14](review/codex-3-4.json) | 재검토 | Codex 중대 오류 지적<br>**Claude** 결제를 전혀 몰라도 '보낸다=출금'으로 20,000원을 고를 수 있다. 따라서 정답률이 높아도 매도대금의 사용 시점을 이해했다고 보기 어렵다.<br>**Codex** ‘출금’과 ‘은행으로 보내기’가 같은 뜻임만 알아도 맞힐 수 있다. 두 한도가 별개의 자금이라서 합산할 수 있다고 오해하는 학습자도 정답을 고를 수 있다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-3-4.json#L153) | [15](review/claude-3-4.json) | [15](review/codex-3-4.json) | 수정 | **Claude** 정산 이유를 몰라도 정답 선택지에 적힌 '매수 대금을 빼고'를 따라 맞힐 수 있다. 질문도 '결제하면?'으로 끝나 출금 가능 금액을 묻는다는 점을 선택지를 읽어야 알 수 있다.<br>**Codex** s2에서 본 50,000원을 기억하거나 유일하게 차감 원리가 적힌 선택지를 골라도 통과할 수 있다. 결제 전과 결제 후 출금 가능 여부를 혼동하는 학습자를 구별하지 못한다. |

## 4-1 내 주식은 지금 얼마일까?

서로 다른 가격에 주식을 사고 평균단가, 주식 평가금액, 현금을 포함한 총자산을 읽어요.

원자료 대조　s1~s5에서 매입금액은 10,000 × 10 + 8,000 × 30 = 340,000원, 평균단가는 340,000 ÷ 40 = 8,500원이다. s6~s8의 현재가 9,000원 기준 평가액은 360,000원, 현금 포함 총자산은 420,000원이다. q1·q2는 현금에 주식 평가액을 합산한다. q3은 280,000 ÷ 50 = 5,600원, q4는 잔량 평균단가 7,000원, q5는 90,000원이다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L21) | [안내·주문](review/claude-4-1.json) | [안내·주문](review/codex-4-1.json) | 참고 | **Claude** '주식을 사면 현금은 줄고'만 읽으면 매수 순간 총자산도 줄어든다고 오해할 수 있다. 실제로는 10,000원에 10주를 산 직후 현금 300,000원과 주식 100,000원으로 합계가 400,000원 그대로다.<br>**Codex** 화면에 '주문 가능액 400,000원'과 '현금 400,000원'이 함께 표시되어 두 금액을 별도 자산으로 오해할 수 있다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L28) | [안내·주문](review/claude-4-1.json) | [안내·주문](review/codex-4-1.json) | 참고 | **Claude** 수업을 순서 없이 들을 수 있으므로 '시장가'를 모르는 학습자는 이유를 모른 채 버튼만 고를 수 있다. 주문 결과인 100,000원과 300,000원은 정확하다.<br>**Codex** 시장가 주문을 처음 접하는 학습자는 실제 거래에서도 표시된 현재가에 반드시 체결된다고 이해할 수 있다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L57) | [안내·주문](review/claude-4-1.json) | [안내·주문](review/codex-4-1.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 8,000원×10주는 80,000원이므로 화면의 100,000원은 틀린 값이다. 같은 가격과 같은 보유 수량인 s4 화면은 80,000원, -20,000원, 380,000원으로 표시되어 두 화면이 서로 모순된다. 또 '각 가격에 산 수량도 함께 반영해요'는 s5 정답의 핵심을 미리 알려 준다.<br>**Codex** 상단 현재가는 8,000원인데 계좌의 10주 평가금액은 100,000원이고 총자산은 400,000원이다. 현재가 기준 평가금액은 80,000원, 평가손익은 -20,000원, 총자산은 380,000원이다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L64) | [안내·주문](review/claude-4-1.json) | [안내·주문](review/codex-4-1.json) | 참고 | **Claude** 화면의 80,000원, -20,000원, 380,000원은 현재가 8,000원과 일치한다. 다만 추가 매수로 평균단가가 내려가는 것을 이익이나 권장 행동으로 오해할 수 있다. 매수 후에도 평가손익은 -20,000원 그대로다.<br>**Codex** 정답 피드백은 '두 번의 매입금액과 보유 수량을 잔고에서 확인'하라고 하지만 후속 잔고에는 총매입금액 340,000원과 합계 40주만 표시된다. |
| [s5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L93) | [14](review/claude-4-1.json) | [15](review/codex-4-1.json) | 재검토 | Codex 중대 오류 지적<br>**Claude** 수량의 영향을 이해하지 못해도 질문과 모순되는 선택지를 지우면 맞힐 수 있다. 현금을 더하는 선택지도 (340,000원+60,000원)÷40주=10,000원이라 8,500원과 맞지 않는다.<br>**Codex** 같은 40주와 매입금액 340,000원은 8,000원에 20주, 9,000원에 20주를 산 경우에도 나온다. 현재 잔고의 합계만으로 실제 매수 수량 분포를 복원할 수 없다. |
| [s6](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L121) | [안내·주문](review/claude-4-1.json) | [안내·주문](review/codex-4-1.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>**Claude** 학습자가 설명대로 9,000원×40주=360,000원을 계산하면 화면의 320,000원과 다르다. 평가손익 -20,000원과 총자산 380,000원도 8,000원 기준이라, 공식을 가르치는 단계에서 공식을 의심하게 만든다.<br>**Codex** 상단 현재가는 9,000원인데 계좌는 40주의 평가금액을 320,000원, 평가손익을 -20,000원, 총자산을 380,000원으로 표시한다. 안내한 계산 원리와 화면이 충돌한다. |
| [s7](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L128) | [12](review/claude-4-1.json) | [15](review/codex-4-1.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>판정 불일치<br>**Claude** 잔고 자료 표에서는 평가금액을 뺐지만 상단 계좌에는 남아 있다. 평가금액의 뜻을 모르는 학습자도 이름이 같은 칸의 360,000원을 옮겨 적으면 정답이 된다.<br>**Codex** 평균단가와 현재가의 차이를 이해하지 못해도 '평가금액'이라는 동일한 항목명을 찾아 360,000원을 복사하면 정답이다. |
| [s8](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L148) | [12](review/claude-4-1.json) | [15](review/codex-4-1.json) | 재검토 | Claude 중대 오류 지적<br>Codex 중대 오류 지적<br>판정 불일치<br>**Claude** 질문의 '남은 현금을 포함한'이 계산에 넣을 항목을 알려 주고, 화면에는 답까지 있다. 현금을 빼먹거나 매입금액을 더하는 오개념이 있어도 정답을 맞힐 수 있다.<br>**Codex** s7에서 이미 같은 계좌의 총자산 420,000원을 확인할 수 있다. s8에서 총자산만 가려도 앞 화면의 숫자를 기억해 답할 수 있다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L176) | [17](review/claude-4-1.json) | [16](review/codex-4-1.json) | 재검토 | 판정 불일치<br>**Claude** 매입가가 없으므로 총자산에 매입금액을 넣는 핵심 오개념을 확인할 수 없다. 의미를 몰라도 보이는 숫자를 모두 쓰면 정답에 이른다.<br>**Codex** 매입금액과 평가금액 중 어떤 값을 총자산에 반영해야 하는지 몰라도 제공된 숫자를 순서대로 계산하면 맞힐 수 있다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L189) | [19](review/claude-4-1.json) | [20](review/codex-4-1.json) | 유지 | **Claude** 표현이 일부 겹치지만 현금, 매입금액, 매도 여부에 관한 오개념을 각각 구별하므로 유지할 가치가 크다.<br>**Codex** 매도 전에는 손실이 확정되지 않으므로 총자산도 줄지 않는다는 오해를 효과적으로 확인할 수 있다. |
| [q3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L202) | [18](review/claude-4-1.json) | [19](review/codex-4-1.json) | 유지 | **Claude** 6,000원에 산 수량이 더 많다는 점만 알면 5,500원과 6,000원 사이의 유일한 값인 5,600원을 계산 없이 고를 수 있다. 이는 개념에 근거한 풀이이므로 오류는 아니지만 새로운 상황에 적용하는지는 확인하지 못한다.<br>**Codex** 5,500원보다 높고 6,000원보다 낮은 보기가 5,600원 하나뿐이므로 정확한 계산 없이도 방향 판단만으로 맞힐 수 있다. |
| [q4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L215) | [15](review/claude-4-1.json) | [12](review/codex-4-1.json) | 재검토 | Codex 중대 오류 지적<br>판정 불일치<br>**Claude** 매도 대금 40,000원을 매입금액 140,000원에서 빼면 100,000원÷15주로 약 6,667원이 된다. 규칙을 배우지 않은 학습자가 하기 쉬운 계산인데 수업에는 이를 바로잡는 설명이 없고 선택지에도 없다.<br>**Codex** 먼저 5,500원에 10주, 다음에 8,500원에 10주를 사면 평균단가는 7,000원이다. 먼저 산 5주의 원가 27,500원을 차감하면 남은 15주의 원가는 112,500원이고 평균단가는 보기 c인 7,500원이다. 기존 평균단가로 원가를 차감하면 보기 a인 7,000원이다. |
| [q5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-1.json#L228) | [18](review/claude-4-1.json) | [18](review/codex-4-1.json) | 유지 | **Claude** 불필요한 매입가와 의미 있는 오답이 있어 q1보다 변별력이 높다. 다만 공식을 외운 학습자는 매입가가 평가금액에 영향을 주지 않는 이유를 몰라도 맞힐 수 있다.<br>**Codex** 주당 현재가와 전체 평가금액을 혼동하거나 매입금액과 평가손익을 선택하는 오류를 구별하기 좋다. 다만 평가손익이라는 용어는 수업 본문에서 명시적으로 정의되지 않았다. |

## 4-2 수익이 났는데 내 돈이 아닌가요?

일부 매도와 손절을 거치며 평가손익과 실현손익을 구분해요.

원자료 대조　s2~s6에서 매도대금 48,000원 중 실현이익은 2,000 × 4 = 8,000원이다. 남은 6주의 평가손익은 12,000원에서 s7·s8의 −6,000원으로 바뀌며 기존 실현손익은 유지된다. s9·s10의 누적 실현손익은 8,000 − 6,000 = 2,000원이다. q1은 평가이익, q2는 실현손실 3,000원, q3은 남은 6주의 평가이익 6,000원이다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L17) | 미평가 | [안내·주문](review/codex-4-2.json) | 미평가 | **Codex** ‘판 수량의 손익’만으로는 매도 대금에서 무엇을 빼야 하는지, 여러 번 매도했을 때 무엇을 합산하는지 모를 수 있다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L24) | 미평가 | [안내·주문](review/codex-4-2.json) | 미평가 | **Codex** 주문 가능액 100,000원을 전부 사용하는 사례에서 실제 시장가 매수도 표시된 현재가에 항상 전량 체결된다고 오해할 수 있다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L42) | 미평가 | [안내·주문](review/codex-4-2.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 상단 현재가 12,000원에 10주를 보유하면 평가금액은 120,000원이다. 현재 화면은 가격이 올라도 평가손익이 변하지 않는다는 잘못된 관찰을 유도한다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L49) | 미평가 | [안내·주문](review/codex-4-2.json) | 미평가 | **Codex** 정답 피드백에는 매도 대금과 손익의 구분이 있지만 대신 매도한 경우에는 48,000원과 6주만 안내해 학습자가 핵심 설명을 놓칠 수 있다. |
| [s5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L67) | 미평가 | [15](review/codex-4-2.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 48,000원 전부를 이익이라고 생각하는 학습자도 ‘누적 실현손익’이라는 항목명만 찾아 정답을 제출할 수 있다. |
| [s6](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L83) | 미평가 | [13](review/codex-4-2.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 현재가를 평가손익으로 착각한 학습자도 12,000원을 입력하면 정답 처리된다. s6에서만 평가손익을 가려도 s5에서 같은 금액을 미리 볼 수 있다. |
| [s7](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L99) | 미평가 | [안내·주문](review/codex-4-2.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 평균단가 10,000원인 6주의 현재가가 9,000원이면 평가손익은 −6,000원이다. 계좌의 +12,000원과 누적 실현손익 +8,000원을 함께 보면 두 손익 모두 그대로라는 s8의 오답을 뒷받침하게 된다. |
| [s8](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L106) | 미평가 | [18](review/codex-4-2.json) | 미평가 | **Codex** s7의 잘못된 계좌 표시를 신뢰하면 직전 시세와 계좌 수치의 관계를 오해할 수 있다. 또한 ‘확정한 손익’이라는 표현이 정답 선택지와 가깝다. |
| [s9](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L130) | 미평가 | [안내·주문](review/codex-4-2.json) | 미평가 | **Codex** ‘손절’이 주문 전에 정의되지 않는다. 정답 피드백의 손실 6,000원과 s8 해설의 이익 8,000원이 함께 주어져 s10은 단순 합산으로도 풀린다. |
| [s10](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L148) | 미평가 | [14](review/codex-4-2.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** ‘총수익률 0%’를 이번 거래 전체가 본전이라는 뜻으로 오해할 수 있다. 계좌의 +2,000원을 복사하면 이 오해를 발견하지 못한다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L172) | 미평가 | [17](review/codex-4-2.json) | 미평가 | **Codex** 선택지 중 ‘아직 확정되지 않은’ 표현이 b에만 있어 가격 상승과 하락을 구분하지 못해도 보유 여부만으로 맞힐 수 있다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L185) | 미평가 | [17](review/codex-4-2.json) | 미평가 | **Codex** 실현손익과 평가손익을 구분하지 못해도 ‘손절’이라는 단어와 음수 선택지, 수량 3주만으로 정답을 찾을 수 있다. |
| [q3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-2.json#L198) | 미평가 | [18](review/codex-4-2.json) | 미평가 | **Codex** 현재가 6,000원과 정답 +6,000원이 우연히 같다. s6에서도 현재가와 평가손익이 12,000원으로 같아 현재가를 그대로 고르는 잘못된 전략이 두 번 연속 성공한다. |

## 4-3 반토막 난 주식은 50% 오르면 회복될까?

예시 자산 그래프로 반등률과 내 수익률의 기준점, 원금 회복에 필요한 상승률을 읽어요.

원자료 대조　s1~s5에서 원금 100만 원이 50만 원으로 줄었다가 75만 원이 됐다. 직전 50만 원 대비 +50%, 원금 대비 −25%이며 저점에서 원금을 회복하려면 +100%가 필요하다. 그래프는 15거래일 단위여서 하루 가격제한폭과 충돌하지 않는다. q1은 20,000 ÷ 80,000 = 25%, q2는 1.1 × 0.9 − 1 = −1%, q3의 분모는 매입금액 200,000원이다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-3.json#L27) | 미평가 | [안내·주문](review/codex-4-3.json) | 미평가 | **Codex** ‘그래프의 비율은 원금 대비예요’만으로는 평가금액 비율 75%를 수익률 +75%로 오해할 수 있다. 평가금액과 반등률의 계산법도 아직 설명하지 않았다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-3.json#L34) | 미평가 | [16](review/codex-4-3.json) | 미평가 | **Codex** 하락 시점의 ‘비중’도 50%여서 반등률 50%와 같은 숫자를 찾는 학습자도 정답을 맞힐 수 있다. 1,000,000원에서 600,000원으로 하락한 뒤 750,000원이 되면 원금 대비 비율은 60%, 반등률은 25%로 달라진다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-3.json#L105) | 미평가 | [14](review/codex-4-3.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 수익률과 반등률을 구별하지 못해도 ‘기준 금액’ 열을 복사해 맞힐 수 있다. s2 해설에서 500,000원이 반등률의 기준이라고 확인한 직후이므로 소거법도 가능하다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-3.json#L176) | 미평가 | [16](review/codex-4-3.json) | 미평가 | **Codex** 표의 매수일 100%를 그대로 선택하거나 ‘반토막은 두 배’라는 표현을 외워도 맞힐 수 있다. 현재가 7,500원에서 회복하려면 약 33.3%가 필요하므로 시작 시점을 구별하는 능력도 확인할 가치가 있다. |
| [s5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-3.json#L245) | 미평가 | [안내·주문](review/codex-4-3.json) | 미평가 | **Codex** ‘반등률과 내 수익률은 분모가 달라요’는 하락 직후 매수한 사람에게는 성립하지 않는다. 5,000원에 매수해 7,500원이 되면 두 비율 모두 +50%다. ‘손실이 클수록’도 손실액과 손실률을 구별해야 한다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-3.json#L260) | 미평가 | [17](review/codex-4-3.json) | 미평가 | **Codex** 공식을 기계적으로 적용해도 통과할 수 있어 20% 반등 후에도 원금에 미달한다는 사실을 실제 금액으로 해석하는지 확인하기 어렵다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-3.json#L285) | 미평가 | [17](review/codex-4-3.json) | 미평가 | **Codex** ‘오른 금액에서’는 초보자가 상승분 10,000원으로 읽을 여지가 있다. 배수 계산이 익숙하지 않으면 왜 1.1과 0.9를 곱하는지도 이해하기 어렵다. |
| [q3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-3.json#L310) | 미평가 | [18](review/codex-4-3.json) | 미평가 | **Codex** ‘내 수익률’은 실제 사용 맥락에서는 하루 수익률도 가리킬 수 있다. 또 ‘매입금액’이라는 단어만 기억해도 맞힐 수 있어 전날보다 올랐는데도 손실 상태인 이유를 이해했는지 확인하기 어렵다. |

## 4-4 +20%와 −20%인데 왜 손해일까?

두 종목의 비중을 비교하고 총평가손익과 총수익률, 매도 뒤 비중을 읽어요.

원자료 대조　s1~s8에서 최초 매입액 비중은 75%·25%다. 손익 합계 −60,000 + 20,000 = −40,000원을 총매입금액 400,000원으로 나누면 −10%다. s9·s10은 현금 60,000원을 제외한 주식 평가액 300,000원 중 240,000원이므로 80%다. q1은 80,000 ÷ 100,000 = 80%, q2는 0.6 × 10% + 0.4 × (−5%) = +4%, q3은 실현이익 5,000원이다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L36) | 미평가 | [안내·주문](review/codex-4-4.json) | 미평가 | **Codex** 평가금액을 매입금액이나 보유 수량으로 이해해도 최초 매수 직후에는 매입금액과 평가금액이 같아 일부 오개념이 드러나지 않는다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L43) | 미평가 | [안내·주문](review/codex-4-4.json) | 미평가 | **Codex** ‘현재가 10,000원에 … 시장가로 매수’라는 표현을 실제 시장에서도 표시된 현재가에 반드시 체결된다는 뜻으로 받아들일 수 있다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L78) | 미평가 | [안내·주문](review/codex-4-4.json) | 미평가 | **Codex** 30주와 20주만 비교하면 가상전자의 비중을 60%라고 생각할 수 있다. 매수 완료 설명은 현금 0원에 집중해 이 차이를 충분히 부각하지 않는다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L113) | 미평가 | [13](review/codex-4-4.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 평가금액 기준을 전혀 이해하지 못해도 75%를 복사해 통과할 수 있다. 현금이 0원이라 총자산을 분모로 사용하는 오류도 검출되지 않는다. |
| [s5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L140) | 미평가 | [안내·주문](review/codex-4-4.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 화면의 현재가와 보유 수량을 곱하면 각각 240,000원과 120,000원이다. 계좌의 총평가금액 400,000원 및 종목별 수익률 0%는 이 시점의 현재가와 양립할 수 없다. 안내문이 −60,000원과 +20,000원까지 제공해 다음 문항도 단순 덧셈이 된다. |
| [s6](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L147) | 미평가 | [13](review/codex-4-4.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 합산 방법을 몰라도 계좌 요약을 읽어 통과한다. 같은 화면의 ‘총수익률 -10%’는 다음 단계 s7의 정답도 미리 공개한다. |
| [s7](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L174) | 미평가 | [14](review/codex-4-4.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 현재 평가금액 360,000원을 분모로 쓰는 오류와 종목 수익률을 단순 평균하는 오류를 실제로 검증하지 못한다. |
| [s8](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L201) | 미평가 | [14](review/codex-4-4.json) | 미평가 | **Codex** 가상전자는 보유 수량, 매입금액, 현재 평가금액이 모두 더 크다. 따라서 수량이 많은 종목이 전체 수익률을 좌우한다고 오해해도 하락 종목을 맞힐 수 있다. |
| [s9](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L245) | 미평가 | [안내·주문](review/codex-4-4.json) | 미평가 | **Codex** 매도 대금 60,000원을 전부 이익으로 생각하거나, 매도 전 가상식품 평가이익 +20,000원이 사라졌다고 생각할 수 있다. 소진 해설에는 매도한 주식의 매입금액 50,000원이 생략되어 있다. |
| [s10](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L280) | 미평가 | [16](review/codex-4-4.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 비중 80%를 복사하면 가상전자를 추가 매수하지 않아도 비중이 66.67%에서 80%로 상승하는 이유를 이해하지 못해도 된다. 계좌의 총수익률 −14.29%를 최초 투자금 대비 전체 손실률로 오해할 가능성도 있다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L315) | 미평가 | [15](review/codex-4-4.json) | 미평가 | **Codex** s10에서 본 ‘가상전자 80%’를 기억해 선택할 수 있다. 현금을 제외해야 하는 이유를 판단하지 않아도 문구에 따라 계산할 수 있다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L340) | 미평가 | [18](review/codex-4-4.json) | 미평가 | **Codex** 가중평균의 계산 절차는 검증하지만 현재 평가금액 비중과 매입금액 비중 중 무엇을 선택해야 하는지는 검증하지 않는다. |
| [q3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-4-4.json#L365) | 미평가 | [17](review/codex-4-4.json) | 미평가 | **Codex** 매도한 주식의 이익만 구하면 되므로 일부 매도 후 실현손익과 평가손익이 동시에 존재하는 상황을 이해했는지는 확인할 수 없다. |

## 5-1 음봉인데 주가가 올랐다고?

가상 시세와 계좌로 연습합니다. 일봉의 방향과 전일보다 오른 정도를 각각 판단해 보세요.

원자료 대조　s1·s2의 12월 21일 고가는 10,800원, 저가는 10,100원이다. s3은 종가 10,300원이 시가 10,500원보다 낮아 음봉이다. s4는 전 거래일 종가 10,000원보다 300원 높아 +3%다. q1·q2는 종가 9,800원이 시가 9,500원보다 높아 양봉이면서 전일 종가 10,000원보다 낮아 −2%인 반대 사례다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-1.json#L26) | 미평가 | [10](review/codex-5-1.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** 일봉의 몸통과 꼬리를 전혀 이해하지 못해도 ‘고가’ 열만 읽어 정답을 맞힐 수 있다. 자료는 충분하지만 정답이 직접 드러난다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-1.json#L99) | 미평가 | [10](review/codex-5-1.json) | 미평가 | Codex 중대 오류 지적<br>**Codex** s1에서 사용한 열 제목 대조 방식을 그대로 반복할 수 있다. 두 문항을 모두 맞혀도 저가와 종가를 일봉 방향 판단에서 구별하는지는 확인되지 않는다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-1.json#L172) | 미평가 | [14](review/codex-5-1.json) | 미평가 | **Codex** 전 거래일 종가 10,600원, 당일 시가 10,500원, 종가 10,300원이라면 두 가격 대비 모두 하락한다. 현재 보기로는 두 문장이 사실이므로 음봉의 정의를 정확히 이해했는지 구별하려면 비교 기준을 명시적으로 물어야 한다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-1.json#L233) | 미평가 | [14](review/codex-5-1.json) | 미평가 | **Codex** 등락률을 계산할 줄 모르는 학습자도 ‘+’만 보고 정답을 고를 수 있다. 저가 10,100원도 출발 가격 후보에 넣으면 종가까지 약 +1.98%이므로 부호만으로는 구별할 수 없다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-1.json#L302) | 미평가 | [17](review/codex-5-1.json) | 미평가 | **Codex** 음봉의 반대가 양봉이라는 용어 지식을 수업 밖에서 가져와야 할 수 있다. 다만 실습과 반대 방향의 사례를 독립적으로 판정하게 하는 구성은 유지할 가치가 있다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-1.json#L327) | 미평가 | [15](review/codex-5-1.json) | 미평가 | **Codex** q1과 같은 가격쌍을 사용해 두 판단의 차이를 연결하는 장점이 있지만, −2%를 질문에 제시하고 유일하게 수치가 맞는 설명을 고르게 해 기준가격과 분모를 잘못 이해한 학습자도 통과할 수 있다. |

## 5-2 차트에서 가격 외에 무엇을 볼 수 있을까?

가상 시세와 계좌로 연습합니다. 거래량이 급증한 날과 이후 종가의 위치를 읽어 보세요.

원자료 대조　s1은 12월 18일 거래량 900주가 최대다. s2의 최근 5일 종가 합계는 51,100원이고 평균 10,220원이 마지막 종가 10,100원보다 120원 높다. s3에서 한 번의 거래량 급증만으로 다음 날 방향을 확정할 수 없다. q1은 500주에서 100주로 거래량이 400주 줄었다는 사실만 확인된다. q2는 종가 11,200원이 5일선보다 300원 높다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-2.json#L26) | 미평가 | [12](review/codex-5-2.json) | 미평가 | **Codex** 최대 거래량과 급증을 같은 개념으로 익힐 수 있다. 거래량이 100주, 110주, 120주, 130주, 140주, 150주로 완만하게 늘어도 최대 거래일은 존재한다. 현재 사례에서는 최고 종가 10,400원인 날도 정답과 같아 가격만 보고 맞힐 수 있다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-2.json#L153) | 미평가 | [15](review/codex-5-2.json) | 미평가 | **Codex** 상단 가상전자 현재가 10,100원이 예시 자료의 마지막 종가와 우연히 같다. 계좌와 예시 자료를 혼동해도 정답을 얻을 수 있다. 선택지의 수치만 읽고 맞힌 경우에도 표에서 올바른 날짜와 열을 찾았는지 확인하기 어렵다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-2.json#L256) | 미평가 | [17](review/codex-5-2.json) | 미평가 | **Codex** 12월 18일 시점의 판단을 묻는데 같은 화면에 12월 21일 종가 10,100원이 보인다. 학습자가 실제로 일어난 하락과 급증 당시 예측할 수 있었던 하락을 혼동할 수 있다. 실제 하락이 보인다는 사실만으로 ‘반드시 낮아져요’가 정답이 되지는 않는다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-2.json#L367) | 미평가 | [19](review/codex-5-2.json) | 미평가 | **Codex** 500주와 100주의 차이가 400이라는 이유로 400명 이탈을 선택하는 오류를 잘 포착한다. 같은 참여자들이 거래 수량만 줄여도 거래량은 400주 감소할 수 있다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-2.json#L392) | 미평가 | [14](review/codex-5-2.json) | 미평가 | **Codex** 5일선의 뜻을 모르더라도 큰 숫자가 위라는 사실만으로 통과할 수 있다. 합격 기준이 2문항 모두 정답이어도 여러 날짜에서 올바른 이동평균을 고르는 능력은 검증되지 않는다. |

## 5-3 매일 양봉인데 주봉은 음봉?

가상 시세와 계좌로 연습합니다. 같은 한 주를 일봉과 주봉으로 읽어 보세요.

원자료 대조　s1~s4에서 월요일 시가 10,000원, 금요일 종가 9,600원, 화요일 고가 10,250원, 목요일 저가 9,480원을 확인했다. s5는 매일 종가가 당일 시가보다 높지만 한 주의 끝은 시작보다 400원 낮다. s6의 종가 합계 49,650원을 5로 나누면 9,930원이다. q1은 주 첫 가격 8,000원과 마지막 가격 8,300원을 비교한다. q2는 둘째부터 여섯째 종가를 포함해 평균은 8,400원이다.

| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |
|---|---|---|---|---|
| [s1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-3.json#L26) | 미평가 | [16](review/codex-5-3.json) | 미평가 | **Codex** 수요일 고가도 10,000원이므로 금액만 기억하면 잘못된 칸을 선택할 수 있다. 현재의 칸 선택 방식은 이 혼동을 구별할 수 있다. |
| [s2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-3.json#L226) | 미평가 | [16](review/codex-5-3.json) | 미평가 | **Codex** 예시 자료와 무관한 상단 현재가 9,600원을 찾아도 정답을 맞힐 수 있어 현재가가 항상 주봉 종가라는 오개념을 발견하기 어렵다. |
| [s3](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-3.json#L426) | 미평가 | [15](review/codex-5-3.json) | 미평가 | **Codex** 모든 가격을 훑어 가장 큰 숫자를 선택해도 맞힐 수 있어 고가와 몸통의 관계를 이해했는지 확인하기 어렵다. |
| [s4](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-3.json#L626) | 미평가 | [15](review/codex-5-3.json) | 미평가 | **Codex** 금요일 종가가 가장 낮더라도 주봉 저가는 목요일에 형성될 수 있다. 현재 자료는 마지막 날이 최저가일 것이라는 오개념을 구별하기 좋다. |
| [s5](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-3.json#L826) | 미평가 | [16](review/codex-5-3.json) | 미평가 | **Codex** 월요일 시가 10,000원·고가 10,500원, 금요일 고가 10,400원·종가 10,300원이라면 금요일 고가가 더 낮아도 주봉은 양봉이다. 또한 낮게 출발하는 날이 있어도 일중 상승액이 더 크면 주봉은 양봉이 된다. |
| [s6](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-3.json#L918) | 미평가 | [13](review/codex-5-3.json) | 미평가 | **Codex** 종가가 9,800원, 10,200원, 9,900원, 10,100원, 10,000원이면 마지막 종가와 5일선이 모두 10,000원이다. 현재 문항만으로는 두 지표가 항상 다르다고 오해할 수 있다. |
| [q1](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-3.json#L1018) | 미평가 | [16](review/codex-5-3.json) | 미평가 | **Codex** 가격쌍을 올바르게 골라도 양봉과 음봉을 반대로 이해할 수 있다. 또한 '주봉 방향'을 전주 종가 대비 주간 등락으로 해석하는 혼동이 가능하다. |
| [q2](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-5-3.json#L1043) | 미평가 | [19](review/codex-5-3.json) | 미평가 | **Codex** 상승하는 가격만 사용해 가장 높은 다섯 종가를 고르는 잘못된 규칙으로도 정답에 도달할 수 있다. |
