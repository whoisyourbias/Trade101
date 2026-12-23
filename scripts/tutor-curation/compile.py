"""보존한 실행 결과를 대조하고 서버 없이 열 수 있는 HTML과 GitHub용 표를 만든다."""

import argparse
import json
import re
import sys
from collections import Counter
from pathlib import Path

from compare import rebuild, remap_balance, remap_screens, tasks
from drafts import load_drafts
from recommend import applied_versions, collect_results, report_rows, summary
from run import (
    BASE,
    DOC,
    MODELS,
    ROOT,
    STAGES,
    WORK,
    digest,
    dump,
    jobs,
    load_source,
    present,
    prompt_for,
    read,
    validate,
)

HERE = Path(__file__).parent
GH = 'https://github.com/whoisyourbias/Trade101/blob/'


def verdict(review):
    if not review['scores']:
        return '참고'
    total = sum(review['scores'])
    return '유지' if total >= 17 else '수정' if total >= 13 else '교체'


def decide(reviews, solves, expected, source_issues):
    flags = []
    for name, review in reviews.items():
        if review['critical']:
            flags.append(name.capitalize() + ' 중대 오류 지적')
    if source_issues:
        flags.append('원자료 검토 의견')
    if len(reviews) < 2 or (expected is not None and len(solves) < 2):
        return '미평가', flags
    a, b = reviews.values()
    if solves:
        answers = [s['answer'] for s in solves.values()]
        if answers[0] != answers[1]:
            flags.append('풀이 불일치')
        if any(answer != expected for answer in answers):
            flags.append('정답표 대조 필요')
    if verdict(a) != verdict(b):
        flags.append('판정 불일치')
    if any(abs(x - y) == 2 for x, y in zip(a['scores'], b['scores'], strict=True)):
        flags.append('기준별 2점 차이')
    return ('재검토' if flags else verdict(a)), flags


def load_record(file, model, stage, method, payload):
    record = read(file)
    prompt = prompt_for(method, stage, payload)
    if record['engine'] != model or record['hash'] != digest(prompt):
        raise ValueError(f'기록과 입력 자료가 다릅니다. {file}')
    output = record.pop('output')
    validate(stage, payload, output)
    return record, prompt, output


def comparisons(folder, method, lessons, balances, partial):
    changes = {}
    screens = read(folder / 'screens.json')
    sources = read(folder / 'sources.json')['lessons']
    for directory in sorted((folder / 'comparisons').glob('*/')):
        source = read(directory / 'revision.json')
        before = source['before']
        code = before.split('/')[0]
        lesson = rebuild(lessons[code], source)
        raw = source['after']
        key = code + '/' + raw['id']
        name = source.get('evaluationId', code + '-' + raw['id'])
        if directory.name != name or not re.fullmatch('[a-zA-Z0-9_-]+', name):
            raise ValueError(f'문항 연결 오류 {directory}')
        packets, answers = present(
            {code: lesson}, remap_balance(source, balances), remap_screens(source, screens)
        )
        traces, reviews, blind, people = [], {}, {}, {}
        known = {directory / 'revision.json'}
        complete = True
        for retry in (False, True):
            if not complete:
                break
            for job in tasks(directory, method, lesson, balances, screens, retry):
                file, model, stage, _, payload = job
                if partial and not file.exists():
                    complete = False
                    break
                known.add(file)
                record, prompt, output = load_record(*job)
                traces.append({**record, 'stage': stage, 'file': str(file.relative_to(DOC)), 'input': prompt})
                if stage == 'review':
                    result = output['items'][raw['id']]
                    reviews[model] = {**result, 'verdict': verdict(result)}
                elif stage == 'blind':
                    blind[model] = output[key]
                else:
                    pid = file.stem.split('-')[1]
                    people.setdefault(pid, {}).setdefault(model, {})[stage] = output[key]
        if not complete:
            continue
        if set(directory.rglob('*.json')) != known:
            raise ValueError(f'미등록 비교 기록 {directory}')
        issues = [i['reason'] for i in sources[code]['issues'] if i['item'] == before.split('/')[1]]
        decision, flags = decide(reviews, blind, answers[key], issues)
        changes[name] = {
            **source,
            'traces': traces,
            'people': people,
            'after': {
                'key': key,
                'raw': raw,
                'prompt': raw.get('instruction') or raw.get('question'),
                'packet': packets[key],
                'feedback': raw.get('feedback'),
                'explanation': raw.get('explanation'),
                'expected': answers[key],
                'blind': blind,
                'decision': decision,
                'flags': flags,
                'reviews': reviews,
                'issues': issues,
            },
        }
    return changes


def records(folder, method, lessons, balances, partial, snapshot):
    traces, reviews, blind, people = [], {}, {}, {}
    known, inputs = set(), {}
    for stage in STAGES:
        for model in MODELS:
            included = snapshot.get(stage) if model == snapshot.get('provider') else None
            if included == []:
                continue
            if (
                partial
                and stage == 'retry'
                and any(
                    not p.exists()
                    for p in known
                    if p.parent.name == 'learner' and p.name.startswith(model + '-')
                )
            ):
                continue
            for key, payload in jobs(stage, folder, method, lessons, balances, model):
                if included is not None and key not in included:
                    continue
                file = folder / stage / f'{model}-{key}.json'
                known.add(file)
                if not file.exists() and partial:
                    continue
                record, prompt, output = load_record(file, model, stage, method, payload)
                inputs[record['hash']] = prompt
                traces.append(
                    {
                        **record,
                        'stage': stage,
                        'id': key,
                        'file': str(file.relative_to(DOC)),
                        'keys': list(payload.get('questions', {})),
                    }
                )
                if stage == 'review':
                    reviews.setdefault(key, {})[model] = output
                elif stage == 'blind':
                    for k, answer in output.items():
                        blind.setdefault(k, {})[model] = answer
                else:
                    pid = key.split('-')[0]
                    group = people.setdefault(pid, {}).setdefault(model, {}).setdefault(stage, {})
                    if group.keys() & output.keys():
                        raise ValueError(f'중복 배정 {key} {model} {stage}')
                    group.update(output)
    if not partial:
        unexpected = (
            set(folder.glob('*/*.json'))
            - known
            - {folder / 'cross/screens.json', folder / 'cross/summary.json'}
        )
        if unexpected:
            raise ValueError(f'미등록 기록 {unexpected}')
    return traces, inputs, reviews, blind, people


def assemble(folder, partial=False, publish=False, progress=False):
    manifest = read(folder / 'manifest.json')
    method = read(folder / 'method.json')
    sources = (
        read(folder / 'sources.json')
        if (folder / 'sources.json').exists() or not partial
        else {'sources': [], 'lessons': {}}
    )
    lessons, files = load_source(manifest['commit'])
    balances = read(folder / 'portfolio.json')
    screens = read(folder / 'screens.json')
    packets, answers = present(lessons, balances, screens)
    snapshot = manifest.get('snapshot', {})
    traces, inputs, reviews, blind, people = records(folder, method, lessons, balances, partial, snapshot)
    profiles = method['personas']
    if len(profiles) != 12 or len({p[0] for p in profiles}) != 12 or len(method['rubric']) != 10:
        raise ValueError('프로필 또는 평가 기준 수 오류')
    for persona in profiles:
        pid = persona[0]
        for model in MODELS:
            attempts = people.get(pid, {}).get(model, {})
            if (
                not partial
                and model != snapshot.get('provider')
                and set(packets) != set(attempts.get('learner', {}))
            ):
                raise ValueError(f'가상 학습자 풀이 누락 {pid} {model}')
    concepts = {c['id']: c for c in json.loads(files[str(BASE / 'concepts.json')]) if 'area' in c}
    items, catalog, pairs, counts, quizzes = [], [], set(), Counter(), Counter()
    for code, lesson in lessons.items():
        file = str(BASE / 'tutorials' / (lesson['id'] + '.json'))
        url = GH + manifest['commit'] + '/' + file
        source = sources['lessons'].get(code, {})
        assessments = reviews.get(code, {})
        catalog.append(
            {
                'code': code,
                'title': lesson['title'],
                'description': lesson['description'],
                'area': lesson['area'],
                'source': source,
                'url': url,
                'hash': digest(files[file]),
                'report': {m: {k: v for k, v in r.items() if k != 'items'} for m, r in assessments.items()},
            }
        )
        for item in lesson['steps'] + lesson['quiz']['questions']:
            item_id = item['id']
            kind = item.get('type', 'QUIZ')
            key = code + '/' + item_id
            concept = item['concept']
            if key in answers:
                counts[concept] += 1
            if kind == 'QUIZ':
                quizzes[concept] += 1
                pairs.add((code, concept))
            results = {m: a['items'][item_id] for m, a in assessments.items()}
            issues = [i['reason'] for i in source.get('issues', []) if i['item'] == item_id]
            decision, flags = decide(results, blind.get(key, {}), answers.get(key), issues)
            for result in results.values():
                result['verdict'] = verdict(result)
            indent = ' ' * (8 if kind == 'QUIZ' else 6)
            line = next(
                n
                for n, s in enumerate(files[file].splitlines(), 1)
                if re.match(indent + r'"id":\s*"' + re.escape(item_id) + '"', s)
            )
            items.append(
                {
                    'key': key,
                    'lesson': code,
                    'id': item_id,
                    'kind': kind,
                    'concept': concept,
                    'url': url + '#L' + str(line),
                    'prompt': item.get('instruction') or item.get('question'),
                    'packet': packets.get(key),
                    **({'screen': screens[key]} if kind in ('INFO', 'ACTION') else {}),
                    'expected': answers.get(key),
                    'feedback': item.get('feedback'),
                    'raw': item,
                    'solution': item.get('solution'),
                    'explanation': item.get('explanation'),
                    'reviews': results,
                    'blind': blind.get(key, {}),
                    'issues': issues,
                    'decision': decision,
                    'flags': flags,
                }
            )
    by_key = {i['key']: i for i in items}
    if set(screens) != {i['key'] for i in items if i['kind'] != 'QUIZ'}:
        raise ValueError('화면 자료 배정 오류')
    if len(balances) != 19 or set(balances) != {
        i['key'] for i in items if i['raw'].get('material', {}).get('source') == 'PORTFOLIO'
    }:
        raise ValueError('동적 잔고 배정 오류')
    if set(counts) != set(concepts) or pairs != {
        (k, c) for k, lesson in lessons.items() for c in lesson['concepts']
    }:
        raise ValueError('수업과 개념 연결 오류')
    ids = {s['id'] for s in sources['sources']}
    for code, source in sources['lessons'].items():
        if not set(source['refs']) <= ids or any(
            code + '/' + i['item'] not in by_key for i in source['issues']
        ):
            raise ValueError(f'수업 근거 참조 오류 {code}')
    if len({i['key'] for i in items}) != len(items):
        raise ValueError('문항 ID 충돌')
    if (
        len(lessons) != 18
        or len(items) != 128
        or len(packets) != 102
        or len(pairs) != 33
        or len(concepts) != 20
    ):
        raise ValueError('수업·문항 배정이 기준과 다릅니다.')
    if any(counts[c] < 3 or quizzes[c] < 1 for c in concepts):
        raise ValueError('숙달 최소 문항 요건 미충족')
    if not partial and (set(sources['lessons']) != set(lessons) or set(blind) != set(packets)):
        raise ValueError('출처 검토 또는 독립 풀이 누락')
    decisions = read(folder / 'decisions.json') if (folder / 'decisions.json').exists() else {}
    for key, decision in decisions.items():
        if (
            key not in by_key
            or decision['verdict'] not in ('유지', '수정', '교체')
            or not decision['reason'].strip()
            or not decision['reference'].startswith(GH.split('/blob/')[0] + '/')
        ):
            raise ValueError(f'팀 판정 근거 오류 {key}')
    drafts = load_drafts(folder, lessons, balances, partial, traces, inputs, snapshot)
    if snapshot:
        for stage in ('review', 'learner', 'retry', 'draft'):
            ids = [t['id'] for t in traces if t['engine'] == snapshot['provider'] and t['stage'] == stage]
            if sorted(ids) != sorted(snapshot[stage]):
                raise ValueError(f'공유 회차의 기록 범위 불일치 {stage}')
    data = {
        'id': folder.name,
        'partial': partial,
        'drafts': drafts,
        'comparisons': comparisons(folder, method, lessons, balances, partial),
        'inputs': inputs,
        'decisions': decisions,
        'manifest': manifest,
        'method': method,
        'lessons': catalog,
        'items': items,
        'concepts': concepts,
        'people': people,
        'traces': traces,
        'tests': read(folder / 'tests.json'),
        'sources': sources['sources'],
    }
    marker = folder / 'cross' / 'summary.json'
    if publish or progress or marker.exists():
        pending = progress or (not publish and bool(read(marker)['pending']))
        collect_results(folder, lessons, balances, data, load_record, decide, verdict, pending)
        data['crossSummary'] = summary(data)
        write_or_check(marker, dump(data['crossSummary'], True) + '\n', not (publish or progress))
    return data


def md(text):
    return text.replace('|', '\\|').replace('\n', ' ')


def learner_stats(data, engine):
    people = [p[engine] for p in data['people'].values() if engine in p]
    expected = {i['key']: i['expected'] for i in data['items'] if i['packet']}
    for stage in ('learner', 'retry'):
        answers = [a['answer'] == expected[k] for p in people for k, a in p.get(stage, {}).items()]
        yield f'{sum(answers)}/{len(answers)}' if answers else '미실행'


def report(data):
    def distribution(scored):
        counts = Counter(i['decision'] for i in data['items'] if bool(i['packet']) == scored)
        return ' · '.join(
            f'{k} {counts[k]}건' for k in ['유지', '수정', '교체', '참고', '재검토', '미평가'] if counts[k]
        )

    commit = data['manifest']['commit']
    result = [
        f'# 평가 기록 · {data["id"]}',
        '',
        f'대상 커밋 [`{commit[:7]}`](https://github.com/whoisyourbias/Trade101/tree/{commit}) · '
        '[검토 방법](../../README.md) · [대시보드 파일](../../index.html) · [원자료](sources.json)',
        '',
        *([data['manifest']['snapshot']['note'], ''] if 'snapshot' in data['manifest'] else []),
        '## 전체 결과',
        '',
        f'- 독립 문항 102개　{distribution(True)}',
        f'- 안내·따라 하기 26개　{distribution(False)}',
        f'- 팀 확정 {len(data["decisions"])}건 · 응답을 보존한 모델 호출 {len(data["traces"])}건',
        '',
        '| 모델 | 문항 검토 | 유지 / 수정 / 교체 | 독립 풀이 정답 | 가상 학습자 첫 정답 | 실습 힌트 후 정답 | 수정안 |',
        '|---|---|---|---|---|---|---|',
    ]
    for engine in MODELS:
        solved = [i['blind'][engine]['answer'] == i['expected'] for i in data['items'] if i['packet']]
        first, retry = learner_stats(data, engine)
        grades = Counter(
            i['reviews'][engine]['verdict'] for i in data['items'] if i['packet'] and engine in i['reviews']
        )
        dist = ' / '.join(str(grades[k]) for k in ['유지', '수정', '교체'])
        drafts = sum(engine in v for v in data['drafts'].values())
        result.append(
            f'| {engine.capitalize()} | {sum(grades.values())}/{len(solved)} | {dist} | {sum(solved)}/{len(solved)} | {first} | {retry} | {drafts} |'
        )
    result.extend(
        [
            '',
            '[화면 자료](screens.json)는 실제 Vue 컴포넌트에서 추출했다. 실습 61개에는 상단 시세와 계좌, '
            '출처와 단위가 있는 표·카드, 선택 가능한 칸을 전달했다. 차트는 수치표로 전달했다. '
            '완료 퀴즈 41개에는 수업명·질문·보기만 제공했다. [평가 지시문](method.json)과 각 원본 기록의 입력 해시를 대조했다.',
            '',
            '독립 풀이와 12종의 가상 학습자 응답은 각각 집계한다. '
            '점수 링크에서 모델별 10개 기준의 근거와 반례, 제안 전문을 확인할 수 있다.',
            '',
            '17~20점은 유지, 13~16점은 수정, 0~12점은 교체다. 등급이 다르거나 중대 지적, '
            '원자료 검토 의견, 독립 풀이 불일치 또는 같은 기준에서 2점 차이가 있으면 재검토한다.',
            '',
        ]
    )
    if data['drafts']:
        total = sum(map(len, data['drafts'].values()))
        result.extend(
            [
                '## 문항별 수정안',
                '',
                f'[수정안 {total}개](drafts/)를 {len(data["drafts"])}개 문항에 연결했다. 대시보드의 **수정 전후 비교**에서 '
                '모델별 제안을 선택하고 직접 편집할 수 있다. [선택 재평가 실행 방법](../../README.md#선택한-수정본-재평가)',
                '',
            ]
        )
    if data.get('recommendations'):
        result.extend(report_rows(data))
    manual = {k: v for k, v in data['comparisons'].items() if not v.get('cross')}
    if manual:
        result.extend(
            [
                '## 수정본 재평가',
                '',
                '원본 집계는 유지한다. 기존 수업에 수정본을 하나씩 넣어 해당 문항의 평가와 독립 풀이, 가상 학습자 응답을 기록했다.',
                '',
                '| 기존 → 수정본 | Claude | Codex | 종합 권고 | 저장 기록 |',
                '|---|---|---|---|---|',
            ]
        )
        for name, revision in manual.items():
            before = next(i for i in data['items'] if i['key'] == revision['before'])
            after = revision['after']
            grades = [
                f'{sum(before["reviews"][m]["scores"]) if m in before["reviews"] else "미평가"} → {sum(after["reviews"][m]["scores"])}'
                for m in MODELS
            ]
            result.append(
                f'| {before["key"]} → {after["key"]} | {grades[0]} | {grades[1]} | '
                f'{before["decision"]} → {after["decision"]} | [수정안과 근거](comparisons/{name}/) |'
            )
        result.append('')
    for lesson in data['lessons']:
        code = lesson['code']
        result.extend(
            [
                f'## {code} {lesson["title"]}',
                '',
                lesson['description'],
                '',
                f'원자료 대조　{md(lesson["source"]["check"])}',
                '',
                '| 원문 | Claude | Codex | 권고 | 판정 근거·검토할 내용 |',
                '|---|---|---|---|---|',
            ]
        )
        for row in data['items']:
            if row['lesson'] != code:
                continue
            cols = [f'[{row["id"]}]({row["url"]})']
            comments = row['flags'] + row['issues']
            for engine in MODELS:
                if engine not in row['reviews']:
                    cols.append('미평가')
                    continue
                review = row['reviews'][engine]
                score = str(sum(review['scores'])) if review['scores'] else '안내·주문'
                cols.append(f'[{score}](review/{engine}-{code}.json)')
                comments.append(f'**{engine.capitalize()}** {review["risk"]}')
            if row['key'] in data['decisions']:
                d = data['decisions'][row['key']]
                comments.append(f'**팀 확정** [{d["verdict"]}]({d["reference"]}) {d["reason"]}')
            result.append('| ' + ' | '.join(cols + [row['decision'], '<br>'.join(map(md, comments))]) + ' |')
        result.append('')
    return '\n'.join(result)


def write_or_check(path, value, check):
    if check:
        if not path.exists() or value != path.read_text(encoding='utf-8'):
            sys.exit(f'재생성 필요 {path}')
    else:
        temporary = path.with_suffix(path.suffix + '.tmp')
        temporary.write_text(value, encoding='utf-8')
        temporary.replace(path)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--check', action='store_true')
    parser.add_argument('--preview', action='store_true')
    publish = parser.add_mutually_exclusive_group()
    publish.add_argument(
        '--publish-progress', metavar='RUN', help='문항 판정과 가상 학습자 진행률을 구분해 공개'
    )
    publish.add_argument('--publish-cross', metavar='RUN', help='완료된 교차 평가를 전수 검증하고 공개')
    args = parser.parse_args()
    target = args.publish_cross or args.publish_progress
    if target and target not in {p.name for p in (DOC / 'runs').iterdir() if p.is_dir()}:
        parser.error('알 수 없는 회차입니다.')
    if target and (args.preview or args.check):
        parser.error('공개와 조회를 동시에 실행할 수 없습니다.')
    if args.preview:
        WORK.mkdir(parents=True, exist_ok=True)
    runs = [
        assemble(
            folder, args.preview, folder.name == args.publish_cross, folder.name == args.publish_progress
        )
        for folder in sorted((DOC / 'runs').iterdir())
        if folder.is_dir()
    ]
    for run in runs:
        print(run['id'], len(run['traces']), Counter(i['decision'] for i in run['items']))
        if not args.preview:
            write_or_check(DOC / 'runs' / run['id'] / 'REPORT.md', report(run), args.check)
    html = (
        (HERE / 'template.html')
        .read_text(encoding='utf-8')
        .replace('/*STYLE*/', (HERE / 'style.css').read_text(encoding='utf-8'))
    )
    app = (HERE / 'app.js').read_text(encoding='utf-8')
    app = app.replace('/*RECOMMEND*/', (HERE / 'recommend.js').read_text(encoding='utf-8'))
    html = html.replace(
        '/*APP*/', app.replace('/*EDITOR*/', (HERE / 'editor.js').read_text(encoding='utf-8'))
    )
    lessons = {p.stem.removeprefix('tutorial-'): read(p) for p in (ROOT / BASE / 'tutorials').glob('*.json')}
    applied = {run['id']: applied_versions(run, lessons) for run in runs}
    html = html.replace('/*APPLIED*/', dump(applied).replace('<', '\\u003c'))
    html = html.replace('/*DATA*/', dump(runs).replace('<', '\\u003c'))
    write_or_check((WORK / 'preview.html') if args.preview else DOC / 'index.html', html, args.check)
