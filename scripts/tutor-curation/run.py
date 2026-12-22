"""Git에 고정된 수업을 읽고 격리된 CLI 세션의 최종 JSON만 수집한다."""

import argparse
import concurrent.futures
import datetime
import hashlib
import json
import subprocess
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DOC = ROOT / 'docs/verification/tutor-curation'
BASE = Path('backend/src/main/resources/tutor')
WORK = ROOT / 'backend/build/tmp/tutor-curation'
MODELS = {'claude': ('opus', 'sonnet'), 'codex': ('gpt-6.3-astra', 'gpt-6.2-sol')}


LEARNER_STAGES = ('learner', 'retry', 'cover', 'recheck', 'matrix', 'recover')
STAGES = ('blind', 'review', *LEARNER_STAGES, 'variant')


def read(path):
    return json.loads(path.read_text(encoding='utf-8'))


def dump(data, pretty=False):
    return json.dumps(data, ensure_ascii=False, indent=2 if pretty else None, allow_nan=False)


def save(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(dump(data, True) + '\n', encoding='utf-8')


def digest(text):
    return hashlib.sha256(text.encode()).hexdigest()


def git(*cmd):
    return subprocess.check_output(['git', *cmd], cwd=ROOT, encoding='utf-8')


def load_source(revision):
    if len(revision) != 40 or any(c not in '0123456789abcdef' for c in revision):
        raise ValueError('대상 Git 커밋의 전체 SHA가 필요합니다.')
    entries = git('ls-tree', '-r', '--name-only', revision, str(BASE / 'tutorials')).splitlines()
    files = {name: git('show', f'{revision}:{name}') for name in entries + [str(BASE / 'concepts.json')]}
    lessons = {Path(name).stem[9:]: json.loads(files[name]) for name in entries}
    return lessons, files


def present(lessons, portfolio):
    """회원에게 보이는 자료와 내부 채점 기준을 분리한다."""
    packets, answers = {}, {}
    for code, lesson in lessons.items():
        intro = []
        for item in lesson['steps'] + lesson['quiz']['questions']:
            if item.get('type') in ('ACTION', 'INFO'):
                intro.append(item['instruction'])
                continue
            key = code + '/' + item['id']
            spec = item.get('answerSpec', item)
            material = item.get('material', {})
            packet = {'prompt': item.get('instruction') or item.get('question')}
            if intro:
                packet['prior'] = intro.copy()
            if 'rows' in material.get('data', {}):
                packet['rows'] = material['data']['rows']
            account = portfolio.get(key, {})
            position = {}
            if material.get('source') == 'PORTFOLIO':
                symbol = material['data']['symbol']
                position = next((h for h in account['holdings'] if h['symbol'] == symbol), {})
                packet['balance'] = {
                    **account,
                    'symbol': symbol,
                    'availableCash': account['cash'] - account['reservedCash'],
                    'availableQuantity': position.get('quantity', 0) - position.get('reservedQuantity', 0),
                }
            if spec.get('type') == 'NUMBER':
                packet['unit'] = spec['unit']
                expected = item['expected']
                answers[key] = (
                    expected['value']
                    if 'value' in expected
                    else {**account, **position, **packet['balance']}[expected['field']]
                )
            else:
                options = spec.get('choices') or spec['targets']
                packet['options'] = [o.get('text') or o['label'] for o in options]
                target = item.get('answerId') or next(iter(item['expected'].values()))
                answers[key] = next(i for i, o in enumerate(options, 1) if o['id'] == target)
            packets[key] = packet
    return packets, answers


def invoke(engine, model, prompt):
    effort = 'high'
    if engine == 'claude':
        cmd = [
            'claude',
            '--print',
            '--model',
            model,
            '--effort',
            effort,
            '--output-format',
            'json',
            '--restricted',
            '--tools',
            '',
            '--strict-mcp-config',
            '--no-session-persistence',
        ]
    else:
        cmd = [
            'codex',
            'exec',
            '-m',
            model,
            '--ignore-user-config',
            '--no-subagents',
            '-c',
            'model_reasoning_effort="high"',
            '-c',
            'project_doc_max_bytes=0',
            '--ephemeral',
            '-s',
            'read-only',
            '--json',
            '-',
        ]
    WORK.mkdir(parents=True, exist_ok=True)
    start = time.monotonic()
    timestamp = datetime.datetime.now(datetime.timezone.utc).isoformat(timespec='seconds')
    with tempfile.TemporaryDirectory(dir=WORK) as folder:
        proc = subprocess.run(
            cmd, cwd=folder, input=prompt, capture_output=True, encoding='utf-8', timeout=600
        )
    if proc.returncode:
        raise ValueError((proc.stdout[-400:] or proc.stderr[-400:]).strip())
    if engine == 'claude':
        response = json.loads(proc.stdout)
        if response.get('is_error'):
            raise ValueError(response.get('result', 'CLI error')[:200])
        text = response['result']
        used = list(response['modelUsage'])
        usage = response['usage']
    else:
        events = [json.loads(line) for line in proc.stdout.splitlines() if line.strip()]
        items = [event['item'] for event in events if event['type'] == 'item.completed']
        if any(i['type'] not in ('agent_message', 'reasoning', 'error', 'plan') for i in items):
            raise ValueError('tool event')
        text = [i['text'] for i in items if i['type'] == 'agent_message'][-1]
        used = [model]
        usage = [event['usage'] for event in events if event['type'] == 'turn.completed'][-1]
    output = json.loads(text.strip().removeprefix('```json').removeprefix('```').removesuffix('```').strip())
    return {
        'engine': engine,
        'model': used,
        'effort': effort,
        'at': timestamp,
        'seconds': round(time.monotonic() - start, 2),
        'hash': digest(prompt),
        'tokens': {k: v for k, v in usage.items() if k.endswith('tokens') and isinstance(v, int)},
        'output': output,
    }


def require(condition, context):
    if not condition:
        raise ValueError(f'잘못된 평가 기록 {context}')


def has_text(value):
    return isinstance(value, str) and bool(value.strip())


def validate(stage, payload, out):
    if stage == 'review':
        data = payload['lesson']
        items = data['steps'] + data['quiz']['questions']
        require(set(out['items']) == {item['id'] for item in items}, data['id'])
        for item in items:
            key = data['id'] + '/' + item['id']
            result = out['items'][item['id']]
            n = 0 if item.get('type') in ('INFO', 'ACTION') else 10
            scores, reasons = result['scores'], result['reasons']
            require(len(scores) == n and all(type(s) is int and 0 <= s <= 2 for s in scores), key)
            require(
                isinstance(reasons, list) and len(reasons) == (n or 1) and all(map(has_text, reasons)), key
            )
            require(
                type(result['critical']) is bool and has_text(result['risk']) and has_text(result['change']),
                key,
            )
        require(all(has_text(out[k]) for k in ('goal', 'teach', 'flow')), data['id'])
    else:
        require(set(out) == set(payload['questions']), set(out) ^ set(payload['questions']))
        for key, val in out.items():
            require(has_text(val['evidence']), key)
            answer = val['answer']
            options = payload['questions'][key].get('options', [])
            if answer is not None:
                require(
                    type(answer) in (int, float) and (not options or answer in range(1, len(options) + 1)),
                    key,
                )
            if stage in ('blind', 'variant'):
                alt = val['alternatives']
                require(isinstance(alt, list) and len(alt) == len(options) and all(map(has_text, alt)), key)


def matrix(run, method, lessons, packets, answers, provider, retry):
    """이미 수집한 첫 답을 유지하고 아직 풀지 않은 조합만 네 묶음으로 나눈다."""
    coverage = read(run / 'coverage.json')
    for pid, _, profile, _, keys in method['personas']:
        assigned = set(keys + coverage[pid])
        remaining = [k for k in packets if k not in assigned]
        wrong = {}
        for index in range(4):
            batch = f'{pid}-{index + 1}'
            subset = {k: packets[k] for k in remaining[index::4]}
            if retry:
                first = read(run / 'matrix' / f'{provider}-{batch}.json')['output']
                wrong.update(retry_questions(lessons, subset, answers, first))
            elif subset:
                yield batch, {'profile': profile, 'questions': subset}
        if wrong:
            yield pid, {'profile': profile, 'questions': wrong}


def retry_questions(lessons, packets, answers, first):
    questions = {}
    for key, packet in packets.items():
        code, step = key.split('/')
        practice = next((s for s in lessons[code]['steps'] if s['id'] == step), None)
        if practice and first[key]['answer'] != answers[key]:
            questions[key] = {**packet, 'previous': first[key], 'hint': practice['feedback']['incorrect']}
    return questions


def jobs(stage, run, method, lessons, portfolio, provider):
    packets, answers = present(lessons, portfolio)
    if stage in ('matrix', 'recover'):
        yield from matrix(run, method, lessons, packets, answers, provider, stage == 'recover')
    if stage == 'variant':
        variants = read(run / 'variants.json')
        yield 'new', {'questions': {k: v['packet'] for k, v in variants.items()}}
    if stage == 'blind':
        groups = [[k for k in packets if k.startswith(c + '/')] for c in lessons]
        for i in range(max(map(len, groups))):
            yield str(i + 1).zfill(2), {'questions': {g[i]: packets[g[i]] for g in groups if i < len(g)}}
    if stage == 'review':
        for code, lesson in lessons.items():
            yield (
                code,
                {
                    'rubric': method['rubric'],
                    'lesson': lesson,
                    'portfolio': {k: v for k, v in portfolio.items() if k.startswith(code + '/')},
                },
            )
    if stage in ('learner', 'retry', 'cover', 'recheck'):
        extra = stage in ('cover', 'recheck')
        coverage = read(run / 'coverage.json') if extra else {}
        for pid, _, profile, _, keys in method['personas']:
            if extra:
                keys = coverage[pid]
            questions = {k: packets[k] for k in keys}
            if stage in ('retry', 'recheck'):
                first = read(run / ('cover' if extra else 'learner') / f'{provider}-{pid}.json')['output']
                questions = retry_questions(lessons, questions, answers, first)
            if questions:
                yield pid, {'profile': profile, 'questions': questions}


def prompt_for(method, stage, payload):
    role = 'learner' if stage in LEARNER_STAGES else 'blind' if stage == 'variant' else stage
    return method['prompts'][role] + '\n' + dump(payload)


def collect(job):
    dest, provider, stage, method, payload = job
    prompt = prompt_for(method, stage, payload)
    if dest.exists():
        prior = read(dest)
        require(prior['engine'] == provider and prior['hash'] == digest(prompt), dest)
        validate(stage, payload, prior['output'])
        return True
    attempts = []
    for _ in range(2):
        try:
            record = invoke(provider, MODELS[provider][int(stage in LEARNER_STAGES)], prompt)
            validate(stage, payload, record['output'])
            save(dest, {**record, 'retries': attempts})
            print(stage, dest.name, record['model'], record['seconds'], flush=True)
            return True
        except (ValueError, KeyError, IndexError, TypeError, subprocess.TimeoutExpired) as exc:
            print(stage, dest.name, type(exc).__name__, str(exc)[:240], flush=True)
            attempts.append(type(exc).__name__)
            if any(x in str(exc).lower() for x in ('usage limit', 'rate limit', 'out of credits')):
                break
    return False


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('run')
    parser.add_argument('stages', nargs='+', choices=STAGES)
    parser.add_argument('--workers', type=int, default=2)
    parser.add_argument('--provider', choices=MODELS)
    options = parser.parse_args()
    run = DOC / 'runs' / options.run
    if not run.is_dir() or run.resolve().parent != (DOC / 'runs').resolve():
        parser.error('runs 아래에 평가 회차 폴더를 먼저 만드세요.')
    method = read(run / 'method.json')
    lessons, _ = load_source(read(run / 'manifest.json')['commit'])
    portfolio = read(run / 'portfolio.json')
    for stage in options.stages:
        queue = [
            (run / stage / f'{p}-{key}.json', p, stage, method, payload)
            for p in MODELS
            if not options.provider or options.provider == p
            for key, payload in jobs(stage, run, method, lessons, portfolio, p)
        ]
        with concurrent.futures.ThreadPoolExecutor(options.workers) as pool:
            results = list(pool.map(collect, sorted(queue, key=lambda job: job[0].stem.split('-', 1)[1])))
            if not all(results):
                raise SystemExit(f'{stage} failed {results.count(False)}')
