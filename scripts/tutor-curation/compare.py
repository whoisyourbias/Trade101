"""한 실습을 교체한 수업을 원래 평가 회차와 분리해 다시 검토한다."""

import argparse
import concurrent.futures
import re
from copy import deepcopy
from functools import partial

from drafts import validate_draft
from materials import validate_rows
from run import (
    DOC,
    MODELS,
    collect,
    digest,
    dump,
    git,
    jobs,
    load_source,
    present,
    read,
    retry_questions,
    save,
)


def capture(run, revision, old_key):
    code, old_id = old_key.split('/')
    lessons, _ = load_source(read(run / 'manifest.json')['commit'])
    original = lessons[code]
    commit = git('rev-parse', '--verify', '--end-of-options', revision + '^{commit}').strip()
    revised, _ = load_source(commit)
    position = next(n for n, step in enumerate(original['steps']) if step['id'] == old_id)
    step = revised[code]['steps'][position]
    source = {'before': old_key, 'commit': commit, 'after': step, 'lessonHash': digest(dump(revised[code]))}
    source['committedAt'] = git('show', '-s', '--format=%cI', commit).strip()
    rebuild(original, source)
    return source


def locate(lesson, item_id):
    for rows in (lesson['steps'], lesson['quiz']['questions']):
        for n, row in enumerate(rows):
            if row['id'] == item_id and row.get('type', 'QUIZ') in ('ANSWER', 'QUIZ'):
                return rows, n
    raise ValueError('비교할 독립 문항이 없습니다.')


def edit(raw, draft, new_id):
    validate_draft(raw, draft)
    if not re.fullmatch(re.escape(raw['id']) + r'-r[0-9a-f]{12}', new_id) or len(new_id) > 50:
        raise ValueError('새 문항 ID 오류')
    updated = deepcopy(raw)
    updated['id'] = new_id
    choices = [{'id': chr(97 + n), 'text': text} for n, text in enumerate(draft['options'])]
    if choices:
        answer = choices[draft['answer'] - 1]['id']
    if 'question' in raw:
        updated.update(
            question=draft['prompt'], choices=choices, answerId=answer, explanation=draft['explanation']
        )
    else:
        updated['instruction'] = draft['prompt']
        if draft.get('rows') is not None:
            updated['material']['data']['rows'] = deepcopy(draft['rows'])
        if choices:
            updated['answerSpec'] = {'type': 'CHOICE', 'choices': choices}
            updated['expected'] = {'choiceId': answer}
        updated['feedback'] = {
            'correct': draft['explanation'],
            'incorrect': draft['hint'],
            'exhausted': draft.get('exhausted') or draft['explanation'],
        }
    return updated


def replace_one(original, before, after):
    code, old_id = before.split('/')
    lesson = deepcopy(original)
    rows, pos = locate(lesson, old_id)
    old = rows[pos]
    material = deepcopy(old.get('material'))
    if material != after.get('material'):
        rows_data = after['material']['data']['rows']
        validate_rows(old, rows_data)
        material['data']['rows'] = rows_data
        if after['answerSpec']['type'] != 'CHOICE':
            raise ValueError('예시 변경 시 보기와 정답을 명시하세요.')
    if (
        lesson['id'] != 'tutorial-' + code
        or old.get('type') != after.get('type')
        or old['concept'] != after['concept']
        or material != after.get('material')
        or any(s['id'] == after['id'] for s in lesson['steps'] + lesson['quiz']['questions'])
    ):
        raise ValueError('수업·개념·자료 또는 새 문항 ID 오류')
    if 'instruction' in old and (
        old.get('tick') != after.get('tick')
        or (after['answerSpec']['type'] == 'SELECT' and old['answerSpec'] != after['answerSpec'])
    ):
        raise ValueError('자료 시점이나 선택 칸 변경은 새 화면 추출이 필요합니다.')
    rows[pos] = after
    return lesson


def rebuild(original, source):
    """새 체크아웃에서도 예시 브랜치 없이 동일한 수업을 복원한다."""
    if 'commit' in source:
        if not re.fullmatch('[0-9a-f]{40}', source['commit']):
            raise ValueError('비교 커밋 오류')
    else:
        if source['engine'] not in (*MODELS, 'manual', 'example'):
            raise ValueError('수정안 출처 오류')
        rows, pos = locate(original, source['before'].split('/')[1])
        if edit(rows[pos], source['draft'], source['after']['id']) != source['after']:
            raise ValueError('저장한 수정안과 재평가 원문이 다릅니다.')
    if 'commit' in source:
        rows, pos = locate(original, source['before'].split('/')[1])
        if rows[pos].get('material') != source['after'].get('material'):
            raise ValueError('자료가 변경된 커밋에는 새 화면 추출이 필요합니다.')
    lesson = replace_one(original, source['before'], source['after'])
    if digest(dump(lesson)) != source['lessonHash']:
        raise ValueError('교체 대상 외 수업 내용 변경 또는 비교 자료 불일치')
    return lesson


def remap_balance(source, balances):
    before = source['before']
    if before not in balances:
        return balances
    result = balances.copy()
    result[before.split('/')[0] + '/' + source['after']['id']] = result.pop(before)
    return result


def remap_screens(source, screens):
    """예시가 바뀐 문항은 수정본으로 렌더링한 Vue 자료만 사용한다."""
    before = source['before']
    after = source['after']
    if 'question' in after:
        return screens
    key = before.split('/')[0] + '/' + after['id']
    result = screens.copy()
    screen = deepcopy(result.pop(before))
    if source.get('draft', {}).get('rows') is not None:
        if not source.get('materialView') or source.get('materialHash') != digest(
            dump([after['material'], source['materialView']])
        ):
            raise ValueError('수정 자료의 Vue 화면이 없거나 변경됐습니다.')
        screen['material'] = deepcopy(source['materialView'])
    if after['answerSpec']['type'] != 'SELECT':
        screen['material']['selection'] = []
    result[key] = screen
    return result


def tasks(folder, method, lesson, balances, screens, retry=False):
    code = lesson['id'].removeprefix('tutorial-')
    source = read(folder / 'revision.json')
    balances = remap_balance(source, balances)
    step = source['after']
    key = code + '/' + step['id']
    lessons = {code: lesson}
    screens = remap_screens(source, screens)
    packets, answers = present(lessons, balances, screens)
    questions = {key: packets[key]}
    for engine in MODELS:
        if not retry:
            _, payload = next(jobs('review', folder, method, lessons, balances, engine, screens))
            review_method = method
            # 이전 수업 단위 기록은 같은 입력 해시로 다시 확인할 수 있어야 한다.
            if source.get('reviewScope') == 'item':
                prompts = method['prompts'].copy()
                prompts['review'] = prompts['review'].removesuffix('모든 id 누락 없이 포함한다.') + (
                    '\n이번에는 reviewId로 지정한 한 문항만 채점한다. 다른 단계는 앞뒤 흐름과 '
                    '정답 노출 여부를 확인할 때만 참고한다. items에는 reviewId 하나만 넣는다.'
                )
                review_method = {**method, 'prompts': prompts}
                payload['reviewId'] = step['id']
            yield folder / 'review' / f'{engine}.json', engine, 'review', review_method, payload
            yield folder / 'blind' / f'{engine}.json', engine, 'blind', method, {'questions': questions}
    for pid, _, profile, _, _ in method['personas']:
        for engine in MODELS:
            name = f'{engine}-{pid}.json'
            batch = questions
            if retry:
                first = read(folder / 'learner' / name)['output']
                batch = retry_questions(lessons, questions, answers, first)
            if batch:
                stage = 'retry' if retry else 'learner'
                yield folder / stage / name, engine, stage, method, {'profile': profile, 'questions': batch}


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('run')
    parser.add_argument('before', help='기존 실습 키 (예: 5-1/s2)')
    parser.add_argument('revision', help='수정본 Git 커밋')
    parser.add_argument('--workers', type=int, default=2)
    args = parser.parse_args()
    run = DOC / 'runs' / args.run
    if run.resolve().parent != (DOC / 'runs').resolve():
        parser.error('잘못된 회차 경로')
    source = capture(run, args.revision, args.before)
    code = args.before.split('/')[0]
    folder = run / 'comparisons' / (code + '-' + source['after']['id'])
    if not re.fullmatch('[a-zA-Z0-9_-]+', folder.name):
        parser.error('잘못된 문항 ID')
    path = folder / 'revision.json'
    if path.exists():
        if source != read(path):
            parser.error('동일한 ID에 다른 비교 기록이 있습니다.')
    else:
        save(path, source)
    method, balances = read(run / 'method.json'), read(run / 'portfolio.json')
    lessons, _ = load_source(read(run / 'manifest.json')['commit'])
    lesson = rebuild(lessons[code], source)
    with concurrent.futures.ThreadPoolExecutor(args.workers) as pool:
        for retry in (False, True):
            results = list(
                pool.map(
                    partial(collect, limits=set()),
                    tasks(folder, method, lesson, balances, read(run / 'screens.json'), retry),
                )
            )
            if not all(results):
                raise SystemExit(f'수정본 검토 실패 {results.count(False)}건')
