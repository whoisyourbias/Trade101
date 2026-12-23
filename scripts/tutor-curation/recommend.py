"""원문, 두 작성자의 후보, 두 평가자의 결과를 서로 다른 축으로 집계한다."""

from collections import Counter

from cross import candidates, evaluation_jobs, packets_for, prepare_views
from drafts import batches
from run import DOC, MODELS, STAGES, digest, read, require


def scores(item):
    return [sum(item['reviews'][m]['scores']) for m in MODELS]


def applied_versions(data, lessons):
    """현재 수업과 내용까지 일치하는 교차 평가본과 재평가본을 원문 키에 연결한다."""
    by_key = {
        key: list(rec['versions'].values())
        for key, rec in data.get('recommendations', {}).items()
        if rec['label'] != '평가 대기'
    }
    for version, entry in data['comparisons'].items():
        if entry.get('reviewScope') == 'item':
            by_key.setdefault(entry['before'], []).append(version)

    result = {}
    for key, versions in by_key.items():
        lesson = lessons.get(key.split('/')[0])
        if not lesson:
            continue
        for version in versions:
            after = data['comparisons'][version]['after']
            if after['decision'] == '유지' and not after['flags'] and (
                after['raw'] in lesson['steps'] or after['raw'] in lesson['quiz']['questions']
            ):
                result[key] = version
    return result


def choose(original, alternatives):
    base = scores(original)
    priority = 1 if max(base) <= 12 else 2 if original['decision'] == '재검토' else 3
    eligible, reasons = [], {}
    for engine, result in alternatives.items():
        after = result['after']
        if after['decision'] == '평가 대기':
            reasons[engine] = ' · '.join(after['flags'])
            continue
        marks = scores(after)
        problems = list(after['flags'])
        if min(marks) < 17:
            problems.append('17점 미만')
        if any(a < b for a, b in zip(marks, base, strict=True)):
            problems.append('평가자 점수 하락')
        if sum(marks) <= sum(base):
            problems.append('합계 개선 없음')
        if not problems:
            eligible.append(((min(marks), sum(marks)), engine))
        reasons[engine] = ' · '.join(problems) or f'두 평가 통과 · 합계 +{sum(marks) - sum(base)}점'
    eligible.sort(reverse=True)
    choice = None
    if any(v['after']['decision'] == '평가 대기' for v in alternatives.values()):
        verdict = '평가 대기'
    elif not eligible:
        verdict = '재작성'
    elif len(eligible) > 1 and eligible[0][0] == eligible[1][0]:
        verdict = '동점 검토'
    else:
        choice = eligible[0][1]
        verdict = choice.capitalize()
        if len(eligible) > 1:
            reasons[choice] += ' · ' + (
                '최저점 우위' if eligible[0][0][0] != eligible[1][0][0] else '합계 우위'
            )
    return {
        'choice': choice,
        'label': verdict,
        'priority': priority,
        'reasons': reasons,
        'versions': {e: r['evaluationId'] for e, r in alternatives.items()},
    }


def collect_results(run, lessons, balances, data, load_record, decide, verdict, allow_pending=False):
    directory = run / 'cross'
    screens = read(run / 'screens.json')
    variants = candidates(run, lessons, balances)
    prepare_views(run, variants)
    packets = packets_for(variants, lessons, balances, screens)
    items = {i['key']: i for i in data['items']}
    known = {directory / 'screens.json'}
    traces = []
    drafts, by_key = {}, {}

    def trace(path, record, stage, prompt):
        known.add(path)
        data['inputs'][record['hash']] = prompt
        info = {k: v for k, v in record.items() if k != 'output'}
        info.update(stage=stage, file=str(path.relative_to(DOC)))
        traces.append(info)
        return info

    writing = {}
    for path, engine, prompt, entries in batches(run, lessons, balances, rewrite=True):
        record = read(path)
        info = trace(path, record, 'draft', prompt)
        for key in entries:
            writing[key, engine] = info

    for key, (name, packet, expected) in packets.items():
        v = variants[name]
        raw, before, author = v['after'], v['before'], v['engine']
        info = writing[before, author]
        drafts.setdefault(before, {})[author] = {**info, 'value': v['draft'], 'version': name}
        by_key.setdefault(before, {})[author] = v
        v['traces'], v['people'] = [info], {}
        v['after'] = {
            'raw': raw,
            'key': key,
            'prompt': packet['prompt'],
            'packet': packet,
            'expected': expected,
            'feedback': raw.get('feedback'),
            'explanation': raw.get('explanation'),
            'issues': items[before]['issues'],
            'reviews': {},
            'blind': {},
        }

    # 평가 입력 생성 시 모델별 응답과 대시보드 집계 필드는 절대 섞지 않는다.
    sources = {
        n: {'after': v['after']['raw'], 'before': v['before'], 'engine': v['engine']}
        for n, v in variants.items()
    }
    for stage in STAGES:
        jobs = evaluation_jobs(
            run,
            stage,
            data['method'],
            lessons,
            balances,
            screens,
            sources,
            packets,
            partial_run=allow_pending,
        )
        for job in jobs:
            path, engine, _, _, payload = job
            if allow_pending and not path.exists():
                continue
            record, prompt, output = load_record(*job)
            info = trace(path, record, stage, prompt)
            if stage == 'review':
                for old, entry in payload['variants'].items():
                    raw = entry['after']
                    code = payload['lesson']['id'].removeprefix('tutorial-')
                    key = code + '/' + raw['id']
                    v = variants[packets[key][0]]
                    require(v['before'] == code + '/' + old, key)
                    review = output['items'][raw['id']]
                    v['after']['reviews'][engine] = {**review, 'verdict': verdict(review)}
                    v['traces'].append(info)
            else:
                for key, answer in output.items():
                    v = variants[packets[key][0]]
                    v['traces'].append(info)
                    if stage == 'blind':
                        v['after']['blind'][engine] = answer
                    else:
                        pid = path.stem.split('-')[1]
                        v['people'].setdefault(pid, {}).setdefault(engine, {})[stage] = answer
    require(set(directory.rglob('*.json')) - {directory / 'summary.json'} == known, '교차 평가 미등록 파일')
    data['crossDigest'] = digest(''.join(digest(p.read_text(encoding='utf-8')) for p in sorted(known)))
    for v in variants.values():
        after = v['after']
        pending = []
        learner_pending = []
        for engine in MODELS:
            if engine not in after['reviews']:
                pending.append(engine.capitalize() + ' 검토 대기')
            if engine not in after['blind']:
                pending.append(engine.capitalize() + ' 풀이 대기')
            answers = [p[engine] for p in v['people'].values() if engine in p]
            if len(answers) != 12:
                learner_pending.append(f'{engine.capitalize()} 첫 답 {len(answers)}/12')
            if after['feedback']:
                missing = sum(
                    a['learner']['answer'] != after['expected'] and 'retry' not in a for a in answers
                )
                if missing:
                    learner_pending.append(f'{engine.capitalize()} 재시도 {missing}건 대기')
        # 전체 공개는 모든 응답이 있어야 한다. 부분 공개의 문항 판정에는 검토와 독립 풀이만 쓴다.
        require(allow_pending or not (pending or learner_pending), after['key'])
        after['learnerPending'] = learner_pending
        after['decision'], after['flags'] = decide(
            after['reviews'], after['blind'], after['expected'], after['issues']
        )
        if pending:
            after['decision'] = '평가 대기'
            after['flags'] = pending + after['flags']
    require(
        {k: set(v) for k, v in drafts.items()} == {k: set(v) for k, v in data['drafts'].items()},
        '수정안 배정',
    )
    require(not (set(variants) & set(data['comparisons'])), '수정본 식별자 충돌')
    data['crossDrafts'] = drafts
    data['recommendations'] = {key: choose(items[key], group) for key, group in by_key.items()}
    data['crossTraces'] = traces
    data['comparisons'] = {**variants, **data['comparisons']}


def summary(data):
    verdicts = Counter(rec['label'] for rec in data['recommendations'].values())
    versions = [v for v in data['comparisons'].values() if v.get('cross')]
    quality_pending = {v['evaluationId'] for v in versions if v['after']['decision'] == '평가 대기'}
    learner_pending = {v['evaluationId'] for v in versions if v['after']['learnerPending']}
    return {
        'questions': len(data['recommendations']),
        'decidedQuestions': len(data['recommendations']) - verdicts['평가 대기'],
        'versions': len(versions),
        'pending': len(quality_pending | learner_pending),
        'qualityPending': len(quality_pending),
        'learnerPending': len(learner_pending),
        'sha256': data['crossDigest'],
        'coverage': {
            m: {
                'review': sum(m in v['after']['reviews'] for v in versions),
                'blind': sum(m in v['after']['blind'] for v in versions),
                'learner': sum(m in p for v in versions for p in v['people'].values()),
                'retry': sum('retry' in p.get(m, {}) for v in versions for p in v['people'].values()),
            }
            for m in MODELS
        },
        'materials': sum('materialView' in v for v in versions),
        'calls': dict(Counter(t['stage'] for t in data['crossTraces'])),
        'decisions': dict(verdicts),
        'selected': {
            key: rec['versions'][rec['choice']]
            for key, rec in data['recommendations'].items()
            if rec['choice']
        },
    }


def report_rows(data):
    totals = summary(data)
    result = [
        '## 수정안 교차 평가',
        '',
        f'문항 {totals["questions"]}개 · 수정안 {totals["versions"]}개 · Vue 예시 화면 {totals["materials"]}개 · 호출 {sum(totals["calls"].values())}건',
        '',
        f'모든 후보를 두 모델이 검토하고 독립 풀이를 마친 {totals["decidedQuestions"]}문항을 판정했다. [선정한 수정안 {len(totals["selected"])}개의 버전 ID](cross/summary.json)는 `selected`에 기록했다. 수업 반영은 별도 승인이 필요하다.',
        '',
        ' · '.join(f'{k} {v}건' for k, v in totals['decisions'].items()),
        '',
        *[
            f'- {m.capitalize()} 평가자 · 검토 {c["review"]}개 · 독립 풀이 {c["blind"]}개 · 가상 학습자 첫 답 {c["learner"]}건 · 재시도 {c["retry"]}건'
            for m, c in totals['coverage'].items()
        ],
        '',
        f'수정안 중 검토 또는 독립 풀이가 남은 후보는 {totals["qualityPending"]}개, 가상 학습자 응답이 남은 후보는 {totals["learnerPending"]}개다. 두 집계는 겹칠 수 있다. 가상 학습자 결과는 참고용이며 추천 점수에 포함하지 않는다.',
        '',
        '점수는 Claude / Codex 순서다. 두 평가가 각 17점 이상이고 원문보다 각각 하락 없이 합계가 올랐으며 재검토 사유가 없는 경우만 추천한다. 둘 다 통과하면 낮은 쪽 점수, 합계 순으로 비교한다. 동점은 사람이 검토한다.',
        '',
        '|순위|문항|원문|Claude 수정안|Codex 수정안|추천|판정 근거|',
        '|---|---|---|---|---|---|---|',
    ]
    items = {i['key']: i for i in data['items']}
    for key, r in sorted(data['recommendations'].items(), key=lambda x: x[1]['priority']):
        code = items[key]['lesson']
        cells = [str(r['priority']), key, ' / '.join(map(str, scores(items[key])))]
        for m in MODELS:
            if m not in r['versions']:
                cells.append('—')
                continue
            version = data['comparisons'][r['versions'][m]]
            reviews = version['after']['reviews']
            points = ' / '.join(
                f'[{sum(reviews[model]["scores"])}](cross/review/{model}-{m}-{code}.json)'
                if model in reviews
                else '대기'
                for model in MODELS
            )
            progress = ' · '.join(version['after']['learnerPending']) or '완료'
            cells.append(f'[안](cross/drafts/{m}/{code}.json) ' + points + '<br>학습자 ' + progress)
        result.append(
            '| '
            + ' | '.join(
                cells
                + [r['label'], '<br>'.join(m.capitalize() + '안 · ' + v for m, v in r['reasons'].items())]
            )
            + ' |'
        )
    return result + ['']
