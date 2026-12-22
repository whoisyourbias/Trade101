"""검증한 문항 ID와 승인본을 대조한 뒤 별도 작업트리의 수업 JSON에만 적용한다."""

import argparse
import difflib
import json
import os
import subprocess
import tempfile
from pathlib import Path

from compare import replace_one
from compile import assemble
from cross import candidates
from run import BASE, DOC, ROOT, WORK, dump, load_source, read, require, save


def validate_lessons(lessons):
    WORK.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=WORK) as path:
        for n, lesson in enumerate(lessons):
            save(Path(path) / str(n) / 'tutorials' / (lesson['id'] + '.json'), lesson)
        # 테스트 결과 캐시가 다른 후보의 성공을 재사용하지 않도록 test 작업을 다시 실행한다.
        subprocess.run(
            ['./gradlew', 'test', '--tests', '*CurationRevisionTest', '--rerun', '--max-workers=2'],
            cwd=ROOT / 'backend',
            check=True,
            timeout=300,
            env={**os.environ, 'CURATION_REVISIONS': path},
        )


def prepare_approved(request, data, lessons):
    require(request['commit'] == data['manifest']['commit'] and request['run'] == data['id'], '승인 회차')
    approved = request['approved']
    require(isinstance(approved, list) and 1 <= len(approved) <= 102, '승인 건수')
    selected, changed = set(), {}
    for row in approved:
        result = data['comparisons'][row['version']]
        before = row['before']
        require(
            row['confirmed'] is True and before == result['before'] and before not in selected, '승인 문항'
        )
        require(
            row['lessonHash'] == result['lessonHash'] and result['after']['raw'] == row['after'],
            '승인본 불일치',
        )
        require(result['after']['decision'] == '유지' and not result['after']['flags'], '재검토 필요')
        if result.get('cross'):
            require(data['recommendations'][before]['label'] != '평가 대기', '다른 수정안 평가 대기')
        selected.add(before)
        code = before.split('/')[0]
        changed[code] = replace_one(changed.get(code, lessons[code]), before, result['after']['raw'])
    return changed


def apply_approved(request, write=True):
    folder = DOC / 'runs' / request['run']
    require(folder.resolve().parent == (DOC / 'runs').resolve() and folder.name == request['run'], '회차')
    data = assemble(folder)
    lessons, files = load_source(data['manifest']['commit'])
    changed = prepare_approved(request, data, lessons)
    patch = []
    paths = []
    for code, lesson in changed.items():
        file = str(BASE / 'tutorials' / (lesson['id'] + '.json'))
        original = files[file]
        current = (ROOT / file).read_text(encoding='utf-8')
        if current != original:
            # 같은 회차에 이미 반영한 승인본은 다시 적용할 수 있다. 그 외의 수정은 덮어쓰지 않는다.
            prior = json.loads(current)
            expected = lessons[code]
            for row in request['approved']:
                if row['before'].split('/')[0] != code:
                    continue
                if row['after'] in prior['steps'] + prior['quiz']['questions']:
                    expected = replace_one(expected, row['before'], row['after'])
            require(
                expected == prior and current == dump(prior, True) + '\n', '수업 파일이 변경됐습니다. ' + file
            )
            if prior == lesson:
                continue
            original = current
        lines = original.splitlines(keepends=True)
        updated = (dump(lesson, True) + '\n').splitlines(keepends=True)
        patch.extend(difflib.unified_diff(lines, updated, 'a/' + file, 'b/' + file, n=len(lines)))
        paths.append(file)
    require(paths, '승인한 수업이 이미 반영됐습니다.')
    validate_lessons(changed.values())
    for options in [['--check'], []] if write else [['--check']]:
        require(
            ROOT.parent.name == '.worktrees' and (ROOT / '.git').is_file(), '별도 작업트리에서 실행하세요.'
        )
        subprocess.run(['git', 'apply', *options, '-'], cwd=ROOT, input=''.join(patch), text=True, check=True)
    return {'files': paths, 'count': len(request['approved']), 'applied': write}


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument('--validate-all', metavar='RUN')
    group.add_argument('--approvals', type=Path)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    if args.validate_all:
        folder = DOC / 'runs' / args.validate_all
        require(folder.resolve().parent == (DOC / 'runs').resolve(), '회차')
        lessons, _ = load_source(read(folder / 'manifest.json')['commit'])
        variants = candidates(folder, lessons, read(folder / 'portfolio.json'))
        validate_lessons(
            replace_one(lessons[v['before'].split('/')[0]], v['before'], v['after'])
            for v in variants.values()
        )
        print('검증한 수정 수업', len(variants))
    else:
        print(apply_approved(read(args.approvals), args.apply))
