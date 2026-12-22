"""수정안을 한 번에 한 문항씩 원수업에 대입하고, 같은 입력으로 두 모델을 검증한다."""

import argparse
import json
import subprocess
from collections import defaultdict
from concurrent.futures import ThreadPoolExecutor
from functools import partial

from compare import edit, remap_balance, remap_screens, replace_one
from drafts import batches, verify
from run import (
    DOC,
    MODELS,
    ROOT,
    STAGES,
    collect,
    digest,
    dump,
    jobs,
    load_source,
    present,
    read,
    require,
    save,
)

TARGETS = """이번 검토는 각 수정안의 독립 평가다. lesson, screens, portfolio는 원래 수업 맥락이다. variants는 기존 ID마다 그 한 문항만 교체한 after(새 문항), screen(새 화면), balance(진입 잔고)다. 원문, 원래 화면 및 원래 정답을 해당 단계에서 모두 제거한 뒤 해당 수정안만 넣어 평가하라. 다른 단계는 원래대로다. 수정안끼리 조합하거나 비교하지 않는다. 원문에 있던 오류가 수정됐으면 그 오류를 지적하지 않는다. 새 화면의 수치와 지문, 실제 채점, 앞뒤 연결을 확인한다. items에는 각 after.id만 키로 쓰고 그 외 원문 id는 출력하지 않는다. 각 점수의 근거는 짧고 구체적으로 쓴다."""


def render_materials(run, variants):
    """원본 진입 상태로 Vue를 렌더링하고 예시 이외의 화면이 바뀌지 않았음을 검사한다."""
    changed = {
        k: {'before': v['before'], 'after': v['after']}
        for k, v in variants.items()
        if v['draft'].get('rows') is not None
    }
    if not changed:
        return {}
    screens = read(run / 'screens.json')
    result = subprocess.run(
        ['node', 'scripts/curation-screens.mjs', run.name, '--variants'],
        input=dump(changed),
        cwd=ROOT / 'frontend',
        text=True,
        capture_output=True,
        check=True,
        timeout=90,
    )
    rendered = json.loads(result.stdout)
    require(rendered.keys() == changed.keys(), 'Vue 화면 누락')
    for name, screen in rendered.items():
        original = screens[changed[name]['before']]
        require({**original, 'material': screen['material']} == screen, '진입 계좌 또는 상단 가격 변경')
        require(not screen['material']['selection'], '보기와 선택 칸 중복')
    return {name: screen['material'] for name, screen in rendered.items()}


def attach(source, view):
    source['materialView'] = view
    source['materialHash'] = digest(dump([source['after']['material'], view]))


def candidates(run, lessons, balances, ready=False):
    result = {}
    for path, author, prompt, entries in batches(run, lessons, balances, rewrite=True):
        if ready and not path.exists():
            continue
        record = read(path)
        verify(record, author, prompt, entries)
        for key, entry in entries.items():
            code, old_id = key.split('/')
            draft = record['output'][key]
            new_id = old_id + '-r' + digest(dump([key, author, draft]))[:12]
            after = edit(entry['raw'], draft, new_id)
            require(after != {**entry['raw'], 'id': new_id}, key)
            lesson = replace_one(lessons[code], key, after)
            name = 'cross-' + code + '-' + new_id
            require(name not in result, name)
            result[name] = {
                'before': key,
                'engine': author,
                'draft': draft,
                'after': after,
                'created': record['at'],
                'lessonHash': digest(dump(lesson)),
                'evaluationId': name,
                'cross': True,
            }
    return result


def prepare_views(run, variants, refresh=False, check=False):
    path = run / 'cross/screens.json'
    if refresh or check:
        views = render_materials(run, variants)
        if refresh:
            save(path, views)
        else:
            require(views == read(path), '수정본 Vue 화면 불일치')
    else:
        views = read(path)
    require(
        set(views) == {n for n, v in variants.items() if v['draft'].get('rows') is not None},
        '수정본 화면 배정',
    )
    for name, view in views.items():
        attach(variants[name], view)


def packets_for(variants, lessons, balances, screens):
    result = {}
    for name, version in variants.items():
        code = version['before'].split('/')[0]
        target = code + '/' + version['after']['id']
        lesson = replace_one(lessons[code], version['before'], version['after'])
        packets, expected = present(
            {code: lesson}, remap_balance(version, balances), remap_screens(version, screens)
        )
        require(target not in result, target)
        result[target] = (name, packets[target], expected[target])
    return result


def evaluation_jobs(
    run, stage, method, lessons, balances, screens, variants, packets, provider=None, partial_run=False
):
    directory = run / 'cross' / stage
    if stage == 'review':
        prompts = method['prompts'].copy()
        prompts['review'] = prompts['review'].split('모든 id 누락 없이 포함한다.')[0] + '\n' + TARGETS
        settings = {**method, 'prompts': prompts}
        grouped = defaultdict(dict)
        for name, packet, _ in packets.values():
            v = variants[name]
            code, original = v['before'].split('/')
            grouped[(code, v['engine'])][original] = {
                'after': v['after'],
                'screen': packet.get('screen'),
                'balance': balances.get(v['before']),
            }
        for (code, author), replacements in grouped.items():
            _, context = next(jobs('review', run, method, {code: lessons[code]}, balances, author, screens))
            for engine in MODELS:
                yield (
                    directory / f'{engine}-{author}-{code}.json',
                    engine,
                    stage,
                    settings,
                    {**context, 'variants': replacements},
                )
        return

    # 같은 수업의 원문, 대체안 또는 앞뒤 문항이 한 풀이에 섞이지 않게 한다.
    groups = defaultdict(list)
    for key in packets:
        groups[key.split('/')[0]].append(key)
    for n in range(max(map(len, groups.values()))):
        subset = {g[n]: packets[g[n]][1] for g in groups.values() if len(g) > n}
        batch = f'{n + 1:02}'
        for engine in MODELS:
            if provider and provider != engine:
                continue
            if stage == 'blind':
                yield directory / f'{engine}-{batch}.json', engine, stage, method, {'questions': subset}
                continue
            for pid, _, profile, _, _ in method['personas']:
                filename = f'{engine}-{pid}-{batch}.json'
                questions = subset
                if stage == 'retry':
                    first_path = run / 'cross/learner' / filename
                    if partial_run and not first_path.exists():
                        continue
                    first = read(first_path)['output']
                    questions = {}
                    for key, packet in subset.items():
                        name, _, expected = packets[key]
                        raw = variants[name]['after']
                        if 'feedback' in raw and first[key]['answer'] != expected:
                            questions[key] = {
                                **packet,
                                'previous': first[key],
                                'hint': raw['feedback']['incorrect'],
                            }
                if questions:
                    yield (
                        directory / filename,
                        engine,
                        stage,
                        method,
                        {'profile': profile, 'questions': questions},
                    )


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('run')
    parser.add_argument('stages', nargs='*')
    parser.add_argument('--workers', type=int, default=4)
    parser.add_argument('--provider', choices=MODELS)
    parser.add_argument('--ready', action='store_true', help='완성된 수업별 수정안의 검토만 먼저 실행')
    parser.add_argument('--check', action='store_true', help='모델 호출 없이 수정본 Vue 화면 대조')
    args = parser.parse_args()
    run = DOC / 'runs' / args.run
    if run.resolve().parent != (DOC / 'runs').resolve() or set(args.stages) - set(STAGES):
        parser.error('회차 또는 단계 오류')
    if args.ready and args.stages != ['review']:
        parser.error('수업 검토 이외의 단계는 모든 수정안이 필요합니다.')
    method, balances, screens = [read(run / (name + '.json')) for name in ('method', 'portfolio', 'screens')]
    lessons, _ = load_source(read(run / 'manifest.json')['commit'])
    variants = candidates(run, lessons, balances, args.ready)
    if args.ready:
        for key, view in render_materials(run, variants).items():
            attach(variants[key], view)
    else:
        check = args.check or (run / 'cross/summary.json').exists()
        prepare_views(run, variants, refresh=not check, check=check)
    packets = packets_for(variants, lessons, balances, screens)
    print(
        '수정안', len(variants), '예시 화면', sum('materialView' in v for v in variants.values()), flush=True
    )
    if args.check:
        return
    limits = set()
    failed = 0
    for stage in args.stages or STAGES:
        queue = [
            j
            for j in evaluation_jobs(
                run, stage, method, lessons, balances, screens, variants, packets, args.provider, bool(failed)
            )
            if not args.provider or j[1] == args.provider
        ]
        with ThreadPoolExecutor(args.workers) as pool:
            failed += list(pool.map(partial(collect, limits=limits), queue)).count(False)
    if failed:
        raise SystemExit(f'교차 평가 누락 {failed}건')


if __name__ == '__main__':
    main()
