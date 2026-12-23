# 문항을 맞힌 것과 개념을 이해한 것을 어떻게 구별했나

[보고서 목차](README.md) · [6장 원고](ai.md) · [전체 평가 기록](../verification/tutor-curation/README.md)

두 모델은 정답을 가린 102문항을 모두 풀었다. 그런데 8주 중 5주가 체결된 뒤 남은 수량을 맞혀도, 계속 사고 싶은 사람이 **정정과 취소 중 무엇을 선택해야 하는지**는 알 수 없다. 그래서 정답 대조와 별개로 어떤 판단을 해야 풀리는지를 평가했다.

## 검토자가 본 것과 풀이자가 본 것

1. **상황을 재현했다.** 첫 회차는 자료가 불완전해 폐기했다. 새 회차는 Spring에서 모범 주문을 재생하고 Vue에서 87개 단계의 시세·잔고·표를 추출했다. 차트의 수치도 전달했지만 색상과 배치의 사용성은 이 방식으로 검증할 수 없다.
2. **풀이와 검토를 분리했다.** 풀이는 제출 전 공개된 자료만 사용했다. 정답, 해설, 보기 내부 ID와 미래 가격을 뺐다. 검토에는 정답표와 수업 전체를 주고, 뒤 문항을 먼저 풀어 주는 해설과 답이 여러 개인 조건도 찾게 했다. 두 모델이 서로의 답을 볼 수 없게 했다.
3. **오개념을 가정했다.** 예컨대 계산 의존형은 계산을 잘해도 분모를 잘못 고를 수 있다. 12종 프로필을 각 모델에 적용했으며 오답을 강요하지 않았다. 실습에서 틀리거나 답을 보류하면 직전 답과 첫 힌트만 더해 한 번 더 물었다. 퀴즈에는 재시도가 없었다.
4. **수정본을 다시 풀었다.** 86문항에서 154개 후보를 만들었다. 작성자와 과거 점수를 감춘 뒤 두 평가자가 원래 수업에 해당 후보 하나만 바꿨다고 가정하고 검토했다. 독립 풀이와 가상 학습자 평가를 반복했다. 작성자 이름을 가려도 같은 모델 계열을 사용한 데서 오는 편향은 남는다.
5. **선정과 반영을 나눴다.** 두 평가자의 유지 판정과 중대 오류 여부를 확인했다. [중간 추천 72개](https://github.com/whoisyourbias/Trade101/pull/189)는 각각 17점 이상, 어느 쪽도 하락하지 않고 합계가 증가해야 한다는 조건을 사용했다. [최종 반영](https://github.com/whoisyourbias/Trade101/pull/190)은 승인 가능한 안 중 원문보다 높은 평균을 기준으로 71개를 고르고 동점 검토에서 7개를 더했다. 예를 들어 3-3/s2는 한 평가자가 1점 낮게 줬지만 둘 다 유지 판정이고 평균이 17.5점에서 18점으로 올라 반영했다.
6. **서비스의 채점도 확인했다.** 문항 ID를 바꿔 기존 정오 이력과 분리했다. [서버 검증](../verification/tutor-curation/runs/2026-12-22-v2/tests.json)은 실제 채점·저장과 고정 제출 이력을 사용한다. 예를 들어 전부 숙달한 뒤 2-5/q3만 틀리면 정정과 취소만 4/5로 바뀌고, 다시 맞히면 회복한다. 가상 학습자의 정답률로 서버 판정을 대신하지 않았다.

검토 기준과 입력 자료는 [평가 설계](../verification/tutor-curation/runs/2026-12-22-v2/method.json), [제출 전 화면](../verification/tutor-curation/runs/2026-12-22-v2/screens.json), [후보별 근거](../verification/tutor-curation/runs/2026-12-22-v2/REPORT.md)에 있다. 아래 점수는 Claude와 Codex 순서로, 각각 20점 만점이다.

## 2-3 퀴즈 1 · 수량과 매수 의도를 함께 묻기

**수정 전** 12점 / 16점

> 8주 중 5주가 체결됐습니다. 추가 체결이 없다면 가격을 정정할 수 있는 최대 수량은?

**수정 후** 18점 / 20점

> 지정가는 매수할 때 주당 낼 수 있는 최고 가격이에요. 8주를 지정가로 매수 주문했고, 그중 5주는 이미 거래가 성사됐어요. 남은 주식도 모두 사고 싶지만 기존 지정가보다 낮은 가격에서만 사고 싶어요. 주문을 바꾸기 전까지 추가 체결이 없다면 어떻게 해야 할까요?

| 보기 | 원문 | 반영한 수정본 |
|---|---|---|
| A | 이미 산 5주 | 5주의 지정가를 낮춰 정정해요. |
| B | **미체결 3주** | 나머지 3주를 취소하고 매수 주문을 끝내요. |
| C | 처음 주문한 8주 | **나머지 3주의 지정가를 낮춰 정정해요.** |
| D | 정정할 수 없음 | 처음 주문한 8주 전체의 지정가를 낮춰 정정해요. |

**두 보기에 3주가 등장한다.** B를 고르면 잔량은 찾았지만 남은 매수 의사와 맞지 않는다. A와 D는 이미 체결된 수량을 바꾸려 한다. C만 남은 수량과 가격 조건을 모두 만족한다. 두 평가자의 ‘판단 필요성’ 점수는 각각 0점에서 1점, 0점에서 2점으로 올랐다. 한 평가자는 수정본에도 판단이 제한적이라고 봤다.

[원문](https://github.com/whoisyourbias/Trade101/blob/ef677feb1f87516ddd77e8e0a9c2dd4061b8bfb6/backend/src/main/resources/tutor/tutorials/tutorial-2-3.json) · [반영본](../../backend/src/main/resources/tutor/tutorials/tutorial-2-3.json) · [Claude 평가](../verification/tutor-curation/runs/2026-12-22-v2/cross/review/claude-codex-2-3.json) · [Codex 평가](../verification/tutor-curation/runs/2026-12-22-v2/cross/review/codex-codex-2-3.json)

## 서로 다른 오개념을 겨냥한 세 문항

아래는 실제 지문과 채점 근거를 줄여 쓴 비교다.

| 수업과 문항 | 원문이 요구한 행동 | 수정본이 요구한 판단 | 두 평가자의 점수 변화 |
|---|---|---|---|
| [2-1 실습 3](../../backend/src/main/resources/tutor/tutorials/tutorial-2-1.json) | 가격을 정하지 않는 주문의 이름을 고른다. | 10,000원에 8주, 10,100원에 6주가 매도 대기 중이다. 지금 10주를 사고 일부는 10,100원도 허용한다면, 시장가로 8주와 2주가 나뉘어 체결되는 보기를 고른다. 10,000원 지정가라면 2주가 남는다. | 8 / 14에서 18 / 19 |
| [4-2 퀴즈 1](../../backend/src/main/resources/tutor/tutorials/tutorial-4-2.json) | 보유 중인 주식의 손익 이름을 맞힌다. | 5,000원에 산 10주 중 3주를 6,000원에 팔고 7주는 4,500원이다. 비용을 제외한 실현이익 3,000원과 평가손실 3,500원을 동시에 설명해야 한다. | 16 / 17에서 18 / 19 |
| [5-1 실습 1](../../backend/src/main/resources/tutor/tutorials/tutorial-5-1.json) | 해당 날짜의 고가를 짚는다. | 장중 10,700원 이상으로 거래됐는지 확인한다. 당일 고가 10,800원을 근거로 삼고 다른 날 고가, 당일 종가, 몸통 끝을 구별한다. | 10 / 10에서 18 / 18 |

## 문항이 바뀌자 가상 학습자는 어디서 틀렸나

12가지 학습자 프로필을 Claude와 Codex에 각각 적용해 한 문항당 24건의 첫 답을 비교했다. 정답을 아는지와 어떤 상황에서 오해하는지를 구분하기 위한 실험이다. 실제 학생 24명을 대상으로 한 결과로 해석할 수 없다.

| 문항 | 원문 정답 | 수정본 정답 | 수정본에서 실제로 나온 오답 |
|---|---:|---:|---|
| 2-1 실습 3 | 24/24 | 20/24 | 4건 모두 시장가를 골랐다. 3건은 [현재가에 10주 전부 매수](../verification/tutor-curation/runs/2026-12-22-v2/cross/learner/codex-P02-07.json), 1건은 [표 위쪽의 비싼 가격부터 매수](../verification/tutor-curation/runs/2026-12-22-v2/cross/learner/codex-P03-07.json)라고 답했다. |
| 2-3 퀴즈 1 | 22/24 | 23/24 | 1건이 [체결된 5주를 포함한 8주 전체 정정](../verification/tutor-curation/runs/2026-12-22-v2/cross/learner/codex-P05-06.json)을 골랐다. 3주 취소는 수량만 계산하면 고를 수 있도록 만든 보기였지만 이번 풀이에서는 아무도 선택하지 않았다. |
| 4-2 퀴즈 1 | 24/24 | 22/24 | 같은 프로필로 푼 [Claude](../verification/tutor-curation/runs/2026-12-22-v2/cross/learner/claude-P07-04.json)와 [Codex](../verification/tutor-curation/runs/2026-12-22-v2/cross/learner/codex-P07-04.json)가 모두 이미 판 3주의 이익도 사라졌다고 답했다. |

**시장가를 고른 24건 중 4건은 체결 결과를 잘못 예측했다.** 원문은 주문 이름만 물어 이 차이를 보여 주지 못했다. 수정본에서 틀린 4건은 첫 힌트를 본 뒤 모두 낮은 매도호가부터 잔량을 세어 8주와 2주로 나누어 답했다. [현재가를 고른 경우](../verification/tutor-curation/runs/2026-12-22-v2/cross/retry/codex-P02-07.json)와 [호가 순서를 뒤집은 경우](../verification/tutor-curation/runs/2026-12-22-v2/cross/retry/codex-P03-07.json)의 재시도 근거를 각각 확인할 수 있다.

정답 수의 증감만으로 문항의 우열을 판단하지 않았다. 해석해야 할 조건이 생겼는지, 오답에서 서로 다른 오해를 읽을 수 있는지, 힌트 뒤에 풀이 근거가 어떻게 달라졌는지를 함께 봤다.

## 더 높은 점수의 후보를 제외한 사례

5-1 실습 3에서 한 후보는 전일 종가 10,600원, 당일 종가 10,300원으로 약 2.83% 하락을 설명했다. 다음 문항은 같은 종목과 거래일인데 전일 종가가 10,000원으로 바뀌어 3% 상승이 된다. 개별 계산은 맞아도 수업 전체의 설명은 모순된다. 5-1 실습 2는 해설이 뒤 실습의 판단 기준을 먼저 알려 줬다.

두 후보 모두 평균 18.5점이었지만 [중대 오류 지적](../verification/tutor-curation/runs/2026-12-22-v2/cross/review/codex-codex-5-1.json)이 있어 제외하고 평균 18점인 후보를 적용했다. 별도로 재작성한 8문항은 두 모델의 재평가를 통과했어도 이번 적용본에 넣지 않았다. 2-3 실습 2는 이 8개에 속한다. 위에서 비교한 2-3 퀴즈 1과 구분해야 한다.

## 평가 결과 다시 계산하기

평가 회차는 [2026-12-22-v2](../verification/tutor-curation/runs/2026-12-22-v2/manifest.json)다. 12월 23일 [반영 커밋](https://github.com/whoisyourbias/Trade101/commit/5c7c77b9)의 실습 53개와 퀴즈 25개에 한정했다. 한 항목은 0~2점이다. 각 열의 합계를 78문항 × 2명에 해당하는 156개 모델 평가로 나눴다.

| 항목 | 원문 합계 | 수정 합계 | 원문 평균 | 수정 평균 |
|---|---:|---:|---:|---:|
| 학습 목표 | 292 | 310 | 1.87 | 1.99 |
| 선수 지식 | 180 | 244 | 1.15 | 1.56 |
| 자료 충분성 | 296 | 311 | 1.90 | 1.99 |
| 판단 필요성 | 94 | 278 | 0.60 | 1.78 |
| 정답 유일성 | 307 | 312 | 1.97 | 2.00 |
| 오답 품질 | 208 | 301 | 1.33 | 1.93 |
| 힌트·해설 | 230 | 308 | 1.47 | 1.97 |
| 독립성 | 129 | 256 | 0.83 | 1.64 |
| 응용 가능성 | 132 | 293 | 0.85 | 1.88 |
| 금융 정확성 | 302 | 309 | 1.94 | 1.98 |
| **20점 만점 총점** | **2,170** | **2,922** | **13.91** | **18.73** |

이 결과는 선택된 문항의 점수가 어떻게 변했는지를 보여 준다. 수정본을 고르는 데 사용한 평가값을 다시 집계했으므로 선택 편향이 있다. 실제 입문자의 학습 효과나 다음 문제 정답률은 측정하지 않았다.

저장소 루트에서 아래 코드를 실행하면 기존 Git 기록과 평가 파일만으로 검산할 수 있다. 모델을 호출하거나 파일을 바꾸지 않는다. 기준 커밋이 로컬에 있어야 한다.

```sh
python3 - <<'PY'
import json
import subprocess
from pathlib import Path

run = Path("docs/verification/tutor-curation/runs/2026-12-22-v2")
lessons = Path("backend/src/main/resources/tutor/tutorials")
models = ("claude", "codex")
original, revised = [], []


def scores(path, item):
    return json.loads(path.read_text(encoding="utf-8"))["output"]["items"].get(item)


for path in sorted(lessons.glob("tutorial-?-?.json")):
    lesson = json.loads(subprocess.check_output(["git", "show", f"5c7c77b9:{path.as_posix()}"]))
    name = lesson["id"].removeprefix("tutorial-")
    for item in lesson["steps"] + lesson["quiz"]["questions"]:
        key, separator, suffix = item["id"].partition("-r")
        if not separator:
            continue
        for model in models:
            original.append(scores(run / "review" / f"{model}-{name}.json", key)["scores"])
            candidates = (run / "cross/review").glob(f"{model}-*-{name}.json")
            matched = [row for file in candidates if (row := scores(file, item["id"]))]
            assert len(matched) == 1 and not matched[0]["critical"]
            revised.append(matched[0]["scores"])

for rows, total in [(original, 2170), (revised, 2922)]:
    assert len(rows) == 156 and all(len(row) == 10 for row in rows)
    columns = [sum(column) for column in zip(*rows)]
    assert sum(columns) == total
    print(columns, round(total / len(rows), 2))

# 보기 번호는 각 버전의 화면 순서다. 수정본의 보기는 원문과 순서가 다를 수 있다.
def answers(folder, key):
    result = {}
    for path in (run / folder).glob("*.json"):
        row = json.loads(path.read_text(encoding="utf-8"))["output"].get(key)
        if row is not None:
            result[path.stem.rsplit("-", 1)[0]] = row["answer"]
    return result


for key, suffix, old_answer, new_answer, counts in [
    ("2-1/s3", "23476d0d6b5c", 2, 1, (24, 20)),
    ("2-3/q1", "9ff41ef35da2", 2, 3, (22, 23)),
    ("4-2/q1", "b6a0c91b0db3", 2, 2, (24, 22)),
]:
    current = f"{key}-r{suffix}"
    old = answers("learner", key)
    new = answers("cross/learner", current)
    assert old.keys() == new.keys() and len(new) == 24
    assert (list(old.values()).count(old_answer), list(new.values()).count(new_answer)) == counts
    print(key, counts)
    if key == "2-1/s3":
        missed = {name for name, answer in new.items() if answer != new_answer}
        retry = answers("cross/retry", current)
        assert len(missed) == 4 and retry == {name: new_answer for name in missed}
        print("힌트 후 정답", len(retry))
PY
```
