"""로컬 브라우저에서 선택한 수정본만 기존 평가 도구로 실행한다."""

import argparse
import json
import secrets
import subprocess
import sys
import threading
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone
from functools import partial
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from compare import edit, locate, replace_one, tasks
from compile import comparisons
from cross import attach, render_materials
from run import DOC, MODELS, WORK, collect, digest, dump, load_source, read, save


class SelectionMismatch(ValueError):
    """화면에서 확인한 문항과 평가 수업이 일치하지 않는다."""


def prepare(selection, lessons):
    before = selection['before']
    code, item_id = before.split('/')
    base = lessons[code]
    rows, n = locate(base, item_id)
    if selection['engine'] not in (*MODELS, 'manual', 'example'):
        raise ValueError('수정안 출처 오류')
    draft = selection['draft']
    updated = edit(rows[n], draft, selection['id'])
    if updated == {**rows[n], 'id': updated['id']}:
        raise SelectionMismatch('기존 문항과 내용이 같습니다. 수정할 내용을 확인하세요.')
    if 'after' in selection and selection['after'] != updated:
        raise SelectionMismatch('미리보기와 평가 문항이 다릅니다. 수정안을 다시 선택하세요.')
    lesson = replace_one(base, before, updated)
    now = datetime.now(timezone.utc)
    evaluation = now.strftime('rev-%Y%m%d-%H%M%S-') + secrets.token_hex(5)
    return {
        'before': before,
        'after': updated,
        'engine': selection['engine'],
        'draft': draft,
        'evaluationId': evaluation,
        'reviewScope': 'item',
        'created': now.isoformat(),
        'lessonHash': digest(dump(lesson)),
    }, lesson


def preview(data):
    name = data['run']
    folder = DOC / 'runs' / name
    if name != folder.name or not folder.is_dir() or folder.resolve().parent != (DOC / 'runs').resolve():
        raise ValueError('등록되지 않은 회차')
    manifest = read(folder / 'manifest.json')
    if data['commit'] != manifest['commit']:
        raise ValueError('대상 커밋 불일치')
    lessons, _ = load_source(manifest['commit'])
    if not isinstance(data['items'], list) or not 1 <= len(data['items']) <= 102:
        raise ValueError('선택한 문항 수 오류')
    if any('after' not in i for i in data['items']):
        raise SelectionMismatch('선택본 미리보기가 없습니다. 새로고침한 뒤 다시 확인하세요.')
    requests = [prepare(i, lessons) for i in data['items']]
    variants = {s['before']: s for s, _ in requests}
    if len(variants) != len(requests):
        raise ValueError('중복된 문항입니다.')
    views = render_materials(folder, variants)
    for key, view in views.items():
        attach(variants[key], view)
    return folder, lessons, requests, views


class Evaluations:
    def __init__(self, workers):
        self.workers = workers
        self.queue = ThreadPoolExecutor(1)
        self.jobs = {}
        self.results = {}
        self.lock = threading.Lock()

    def submit(self, data):
        folder, lessons, requests, views = preview(data)
        name = folder.name
        for entry in data['items']:
            if views.get(entry['before']) != entry.get('materialView'):
                raise SelectionMismatch('미리보기와 Vue 예시 화면이 다릅니다. 자료를 다시 확인하세요.')
        keys = {s['before'] for s, _ in requests}
        with self.lock:
            busy = {
                j['before']
                for j in self.jobs.values()
                if j['run'] == name and j['state'] in ('queued', 'running', 'publishing')
            }
            if len(keys) != len(requests) or busy & keys:
                raise ValueError('이미 대기 중이거나 평가 중인 문항입니다.')
            for source, lesson in requests:
                key = source['evaluationId']
                self.jobs[key] = {
                    'run': name,
                    'before': source['before'],
                    'id': source['after']['id'],
                    'engine': source['engine'],
                    'prompt': source['draft']['prompt'],
                    'key': key,
                    'state': 'queued',
                    'done': 0,
                    'total': 0,
                }
                self.queue.submit(self.evaluate, folder, lessons, lesson, source)
            return [j.copy() for j in self.jobs.values()]

    def evaluate(self, folder, lessons, lesson, source):
        key = source['evaluationId']
        dest = folder / 'comparisons' / key
        tmp = WORK / 'evaluations' / key
        job = self.jobs[key]
        try:
            job['state'] = 'running'
            method = read(folder / 'method.json')
            balances = read(folder / 'portfolio.json')
            save(tmp / 'revision.json', source)
            with ThreadPoolExecutor(self.workers) as pool:
                for retry in (False, True):
                    jobs = list(tasks(tmp, method, lesson, balances, read(folder / 'screens.json'), retry))
                    job['total'] += len(jobs)
                    failed = 0
                    worker = partial(collect, limits=set())
                    for future in as_completed([pool.submit(worker, j) for j in jobs]):
                        if not future.result():
                            failed += 1
                        job['done'] += 1
                    if failed:
                        raise ValueError(f'검증 실패 {failed}건')
            job['state'] = 'publishing'
            dest.parent.mkdir(parents=True, exist_ok=True)
            tmp.rename(dest)
            try:
                result = comparisons(folder, method, lessons, balances, False)[key]
                subprocess.run([sys.executable, str(Path(__file__).with_name('compile.py'))], check=True)
            except Exception:
                dest.rename(tmp)
                raise
            self.results[key] = result
            job['state'] = 'done'
        except Exception as exc:
            print(key, type(exc).__name__, str(exc)[:160], file=sys.stderr, flush=True)
            job.update(
                state='failed',
                error='일부 응답 또는 기록 검증에 실패했습니다. 서버 로그를 확인한 뒤 다시 평가하세요.',
            )


class Handler(BaseHTTPRequestHandler):
    def send(self, value, status=200, html=False):
        data = (value if html else dump(value)).encode('utf-8')
        self.send_response(status)
        self.send_header('Content-Type', ('text/html' if html else 'application/json') + '; charset=utf-8')
        self.send_header('Cache-Control', 'no-store')
        self.send_header('X-Content-Type-Options', 'nosniff')
        self.send_header('X-Frame-Options', 'DENY')
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def allowed(self):
        return self.headers.get('Host') == self.server.address

    def do_GET(self):
        if not self.allowed():
            return self.send({}, 403)
        if self.path in ('/', '/index.html'):
            if self.server.preview:
                return self.send((WORK / 'preview.html').read_text(encoding='utf-8'), html=True)
            html = (DOC / 'index.html').read_text(encoding='utf-8')
            html = html.replace("default-src 'none';", "default-src 'none'; connect-src 'self';")
            html = html.replace('</head>', f'<meta name="evaluation" content="{self.server.token}"></head>')
            return self.send(html, html=True)
        if self.path == '/api/jobs':
            with self.server.pool.lock:
                jobs = [j.copy() for j in self.server.pool.jobs.values()]
            return self.send(jobs)
        if self.path.startswith('/api/results/'):
            result = self.server.pool.results.get(self.path.removeprefix('/api/results/'))
            if result:
                return self.send(result)
        self.send({}, 404)

    def do_POST(self):
        if (
            self.server.preview
            or not self.allowed()
            or self.path not in ('/api/evaluate', '/api/preview', '/api/apply')
            or self.headers.get('Origin') != 'http://' + self.server.address
            or self.headers.get_content_type() != 'application/json'
            or self.headers.get('X-Evaluation') != self.server.token
        ):
            return self.send({}, 403)
        try:
            length = int(self.headers.get('Content-Length', '0'))
            if not 0 < length <= 2000000:
                return self.send({'error': '잘못된 입력 크기입니다.'}, 413)
            body = json.loads(self.rfile.read(length))
            if self.path == '/api/preview':
                return self.send(preview(body)[3])
            if self.path == '/api/apply':
                from approve import apply_approved

                try:
                    with self.server.approval_lock:
                        return self.send(apply_approved(body))
                except ValueError as exc:
                    return self.send({'error': str(exc)}, 409)
            jobs = self.server.pool.submit(body)
        except subprocess.SubprocessError:
            return self.send(
                {'error': '화면 또는 수업 검증에 실패했습니다. 로컬 실행 환경을 확인하세요.'}, 409
            )
        except SelectionMismatch as exc:
            return self.send({'error': str(exc)}, 409)
        except (ValueError, TypeError, KeyError, AttributeError, IndexError, RecursionError, OverflowError):
            return self.send({'error': '수정안의 필수 항목과 문항 ID, 평가 대기 상태를 확인하세요.'}, 400)
        self.send(jobs, 202)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--preview', action='store_true', help='진행 중인 회차를 읽기 전용으로 표시')
    parser.add_argument('--port', type=int, default=5185)
    parser.add_argument('--workers', type=int, choices=range(1, 7), default=4)
    args = parser.parse_args()
    server = ThreadingHTTPServer(('127.0.0.1', args.port), Handler)
    server.preview = args.preview
    server.address = f'127.0.0.1:{server.server_port}'
    server.token = secrets.token_hex(32)
    server.pool = Evaluations(args.workers)
    server.approval_lock = threading.Lock()
    print('http://' + server.address + '/#changes', flush=True)
    server.serve_forever()
