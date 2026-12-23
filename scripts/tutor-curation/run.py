"""Git에 고정된 수업을 읽고 격리된 CLI 세션의 최종 JSON만 수집한다."""

import argparse
import concurrent.futures
import datetime
import hashlib
import json
import subprocess
import tempfile
import time
from functools import partial
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DOC = ROOT / 'docs/verification/tutor-curation'
BASE = Path('backend/src/main/resources/tutor')
WORK = ROOT / 'backend/build/tmp/tutor-curation'
MODELS = {'claude': ('opus', 'sonnet'), 'codex': ('gpt-6.3-astra', 'gpt-6.2-sol')}


LEARNER_STAGES = ('learner', 'retry')
STAGES = ('blind', 'review', *LEARNER_STAGES)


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


def validate_screen(screen, item, key):
    require(screen['prices'] and len(screen['account']['fields']) == 9, key)
    if item['type'] != 'ANSWER':
        return
    table = screen['material']
    headers, rows = table['headers'], table['rows']
    require(table['kind'] == item['material']['kind'] and headers and rows and table['source'], key)
    require(all(len(row) == len(headers) for row in rows), key)
    count = len(item['answerSpec'].get('targets', []))
    cells = table['selection']
    require(sorted(c['option'] for c in cells) == list(range(1, count + 1)), key)
    require(len({(c['row'], c['column']) for c in cells}) == count, key)
    require(all(0 <= c['row'] < len(rows) and 0 <= c['column'] < len(headers) for c in cells), key)


def numeric_answer(item, portfolio, key):
    spec = item['expected']
    if 'value' in spec:
        return spec['value']
    account = portfolio[key]
    symbol = item['material']['data']['symbol']
    position = next((h for h in account['holdings'] if h['symbol'] == symbol), {})
    fields = {
        **account,
        **position,
        'availableCash': account['cash'] - account['reservedCash'],
        'availableQuantity': position.get('quantity', 0) - position.get('reservedQuantity', 0),
    }
    return fields[spec['field']]


def present(lessons, portfolio, screens):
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
            packet = {'title': lesson['title'], 'prompt': item.get('instruction') or item.get('question')}
            if item.get('type') == 'ANSWER':
                validate_screen(screens[key], item, key)
                packet['screen'] = screens[key]
                if intro:
                    packet['prior'] = intro.copy()
                intro.append(item['instruction'])
            if spec.get('type') == 'NUMBER':
                packet['unit'] = spec['unit']
                answers[key] = numeric_answer(item, portfolio, key)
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
        items = (
            [v['after'] for v in payload['variants'].values()]
            if 'variants' in payload
            else data['steps'] + data['quiz']['questions']
        )
        if 'reviewId' in payload:
            items = [item for item in items if item['id'] == payload['reviewId']]
            require(len(items) == 1, '재평가 대상 문항')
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
            if stage == 'blind':
                alt = val['alternatives']
                require(isinstance(alt, list) and len(alt) == len(options) and all(map(has_text, alt)), key)


def retry_questions(lessons, packets, answers, first):
    questions = {}
    for key, packet in packets.items():
        code, step = key.split('/')
        practice = next((s for s in lessons[code]['steps'] if s['id'] == step), None)
        if practice and first[key]['answer'] != answers[key]:
            questions[key] = {**packet, 'previous': first[key], 'hint': practice['feedback']['incorrect']}
    return questions


def jobs(stage, run, method, lessons, portfolio, provider, screens=None):
    if screens is None:
        screens = read(run / 'screens.json')
    if stage == 'review':
        for code, lesson in lessons.items():
            for step in lesson['steps']:
                key = code + '/' + step['id']
                validate_screen(screens[key], step, key)
            yield (
                code,
                {
                    'rubric': method['rubric'],
                    'lesson': lesson,
                    'portfolio': {k: v for k, v in portfolio.items() if k.startswith(code + '/')},
                    'screens': {code + '/' + s['id']: screens[code + '/' + s['id']] for s in lesson['steps']},
                },
            )
        return

    # 같은 요청의 다른 문제에 다음 단계 가격이나 정답 단서가 섞이지 않게 한다.
    packets, answers = present(lessons, portfolio, screens)
    groups = [[k for k in packets if k.startswith(c + '/')] for c in lessons]
    for i in range(max(map(len, groups))):
        batch = f'{i + 1:02}'
        subset = {group[i]: packets[group[i]] for group in groups if i < len(group)}
        if stage == 'blind':
            yield batch, {'questions': subset}
            continue
        for pid, _, profile, _, _ in method['personas']:
            name = f'{pid}-{batch}'
            questions = subset
            if stage == 'retry':
                first = read(run / 'learner' / f'{provider}-{name}.json')['output']
                questions = retry_questions(lessons, subset, answers, first)
            if questions:
                yield name, {'profile': profile, 'questions': questions}


def prompt_for(method, stage, payload):
    role = 'learner' if stage in LEARNER_STAGES else stage
    return method['prompts'][role] + '\n' + dump(payload)


def limited(exc):
    message = str(exc).lower().replace('_', ' ')
    return any(x in message for x in ('usage limit', 'rate limit', 'out of credits', 'hour limit'))


def collect(job, limits=None):
    dest, provider, stage, method, payload = job
    prompt = prompt_for(method, stage, payload)
    if dest.exists():
        prior = read(dest)
        require(prior['engine'] == provider and prior['hash'] == digest(prompt), dest)
        validate(stage, payload, prior['output'])
        return True
    attempts = []
    for _ in range(2):
        if limits is not None and provider in limits:
            return False
        try:
            record = invoke(provider, MODELS[provider][int(stage in LEARNER_STAGES)], prompt)
            validate(stage, payload, record['output'])
            save(dest, {**record, 'retries': attempts})
            print(stage, dest.name, record['model'], record['seconds'], flush=True)
            return True
        except (ValueError, KeyError, IndexError, TypeError, subprocess.TimeoutExpired) as exc:
            print(stage, dest.name, type(exc).__name__, str(exc)[:240], flush=True)
            attempts.append(type(exc).__name__)
            if limited(exc):
                if limits is not None:
                    limits.add(provider)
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
            worker = partial(collect, limits=set())
            results = list(pool.map(worker, sorted(queue, key=lambda job: job[0].stem.split('-', 1)[1])))
            if not all(results):
                raise SystemExit(f'{stage} failed {results.count(False)}')
