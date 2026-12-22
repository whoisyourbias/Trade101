"""저장한 수정안과 선택 재평가를 외부 호출 없이 검사한다."""

import unittest
from collections import Counter
from copy import deepcopy
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

from compare import rebuild, remap_balance, remap_screens, tasks
from compile import assemble, comparisons
from run import DOC, MODELS, load_source, present, read, save
from serve import Evaluations, SelectionMismatch, prepare


class ComparisonTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = DOC / 'runs/2026-12-22-v2'
        cls.data = assemble(cls.folder)
        cls.commit = cls.data['manifest']['commit']
        cls.lessons, _ = load_source(cls.commit)
        cls.balances = read(cls.folder / 'portfolio.json')
        cls.screens = read(cls.folder / 'screens.json')

    def selection(self, key, model='codex', proposal=None):
        # 형식 변환과 원형 유지 경로를 특정 회차의 모델 권고와 분리해 재현한다.
        retain = key == '5-1/s1' and model == 'codex'
        draft = (
            deepcopy(proposal)
            if proposal
            else {
                'prompt': f'{key} {model} 테스트용 수정 지문',
                'options': [] if retain else ['첫 번째', '두 번째', '세 번째', '네 번째'],
                'answer': None if retain else 2,
                'hint': '' if '/q' in key else '시점을 확인해 보세요.',
                'explanation': '테스트용 해설입니다.',
                'note': '선택한 문항 전달 확인',
            }
        )
        return {'before': key, 'engine': model, 'draft': draft, 'id': key.split('/')[1] + '-r0123456789ab'}

    def test_proposals_cover_recommendations_and_keep_materials(self):
        recommendations = [i for i in self.data['items'] if i['decision'] in ('수정', '교체')]
        self.assertTrue(recommendations)
        for item in recommendations:
            self.assertCountEqual(MODELS, self.data['drafts'][item['key']])
        expected = {
            (i['key'], engine)
            for i in self.data['items']
            for engine in MODELS
            if i['packet'] and sum(i['reviews'][engine]['scores']) < 17
        }
        self.assertEqual(expected, {(k, m) for k, v in self.data['drafts'].items() for m in v})
        for key, proposals in self.data['drafts'].items():
            code = key.split('/')[0]
            for model in proposals:
                with self.subTest(key=key, model=model):
                    source, lesson = prepare(
                        self.selection(key, model, proposals[model]['value']), self.lessons
                    )
                    self.assertEqual(lesson, rebuild(self.lessons[code], source))
                    packets, answers = present(
                        {code: lesson},
                        remap_balance(source, self.balances),
                        remap_screens(source, self.screens),
                    )
                    after = code + '/' + source['after']['id']
                    self.assertNotIn(key, packets)
                    self.assertIn(after, answers)
                    if key in self.balances:
                        self.assertEqual(self.screens[key]['account'], packets[after]['screen']['account'])
                        self.assertNotIn(key, remap_balance(source, self.balances))

    def test_blind_and_learner_jobs_include_only_selected_question(self):
        for key in ('1-2/q2', '1-1/s4'):
            selection = self.selection(key)
            source, lesson = prepare(selection, self.lessons)
            after = key.split('/')[0] + '/' + selection['id']
            with TemporaryDirectory() as temp:
                folder = Path(temp)
                save(folder / 'revision.json', source)
                args = folder, self.data['method'], lesson, self.balances, self.screens
                jobs = list(tasks(*args))
                self.assertEqual(Counter(review=2, blind=2, learner=24), Counter(j[2] for j in jobs))
                for path, _, stage, _, payload in jobs:
                    if stage == 'review':
                        self.assertEqual(lesson, payload['lesson'])
                        continue
                    self.assertEqual([after], list(payload['questions']))
                    packet = payload['questions'][after]
                    self.assertFalse(
                        {'hint', 'explanation', 'expected', 'feedback', 'answerId'}.intersection(packet)
                    )
                    if key in self.screens:
                        self.assertEqual(self.screens[key]['account'], packet['screen']['account'])
                    else:
                        self.assertNotIn('screen', packet)
                    if stage == 'learner':
                        save(path, {'output': {after: {'answer': None}}})
                retry = list(tasks(*args, True))
                self.assertEqual(0 if key == '1-2/q2' else 24, len(retry))
                for *_, payload in retry:
                    self.assertEqual(selection['draft']['hint'], payload['questions'][after]['hint'])

    def test_rejects_invalid_ids_answers_and_changed_records(self):
        selection = self.selection('1-2/q2')
        for data in ({'id': 'q2'}, {'id': '../q2'}, {'before': '1-1/s3'}, {'engine': 'invalid'}):
            with self.assertRaises(ValueError):
                prepare({**selection, **data}, self.lessons)
        for fields in (
            {'options': ['A'] * 4},
            {'answer': 0},
            {'prompt': ' '},
            {'answer': True},
            {'options': [], 'answer': None},
        ):
            draft = {**selection['draft'], **fields}
            with self.assertRaises(ValueError):
                prepare({**selection, 'draft': draft}, self.lessons)
        source, _ = prepare(selection, self.lessons)
        source['after']['question'] = '원문과 다름'
        with self.assertRaises(ValueError):
            rebuild(self.lessons['1-2'], source)

    def test_batch_is_validated_before_enqueuing_and_busy_keys_are_blocked(self):
        pool = Evaluations(2)
        self.addCleanup(pool.queue.shutdown)
        a, b = self.selection('1-2/q2'), self.selection('1-1/s4')
        for selection in (a, b):
            selection['after'] = prepare(selection, self.lessons)[0]['after']
        data = {'run': self.folder.name, 'commit': self.commit, 'items': [a, b]}
        with patch.object(pool.queue, 'submit') as submit:
            for invalid in (
                {'items': []},
                {'items': [a, a]},
                {'items': [a, {**b, 'id': '../'}]},
                {'commit': 'bad'},
                {'run': '../'},
            ):
                with self.assertRaises(ValueError):
                    pool.submit({**data, **invalid})
            submit.assert_not_called()
            jobs = pool.submit(data)
            self.assertEqual(2, submit.call_count)
            self.assertEqual(2, len({j['key'] for j in jobs}))
            self.assertEqual({'1-2/q2', '1-1/s4'}, {j['before'] for j in jobs})
            with self.assertRaises(ValueError):
                pool.submit(data)
            self.assertEqual(2, submit.call_count)

    def test_candle_preview_mismatch_stops_entire_batch_before_model_calls(self):
        pool = Evaluations(1)
        self.addCleanup(pool.queue.shutdown)
        a, b = self.selection('1-2/q2'), self.selection('5-1/s1', 'claude')
        a['after'] = prepare(a, self.lessons)[0]['after']
        data = {'run': self.folder.name, 'commit': self.commit, 'items': [a, b]}
        with patch.object(pool.queue, 'submit') as submit:
            with self.assertRaises(SelectionMismatch):
                pool.submit(data)
            b['after'] = prepare(self.selection('5-1/s1', 'codex'), self.lessons)[0]['after']
            with self.assertRaises(SelectionMismatch):
                pool.submit(data)
            submit.assert_not_called()
            b['after'] = prepare(self.selection('5-1/s1', 'claude'), self.lessons)[0]['after']
            jobs = pool.submit(data)
            self.assertEqual('claude', jobs[1]['engine'])
            self.assertEqual(b['draft']['prompt'], jobs[1]['prompt'])
            self.assertEqual(b['id'], jobs[1]['id'])

    def test_candle_review_and_solvers_use_selected_instruction_and_options(self):
        original = self.lessons['5-1']['steps'][0]
        for engine in MODELS:
            selection = self.selection('5-1/s1', engine)
            source, lesson = prepare(selection, self.lessons)
            after = source['after']
            self.assertNotEqual(original['instruction'], after['instruction'])
            self.assertEqual('CHOICE' if engine == 'claude' else 'SELECT', after['answerSpec']['type'])
            options = selection['draft']['options'] or [t['label'] for t in original['answerSpec']['targets']]
            with TemporaryDirectory() as temp:
                folder = Path(temp)
                save(folder / 'revision.json', source)
                jobs = list(tasks(folder, self.data['method'], lesson, self.balances, self.screens))
                self.assertEqual(28, len(jobs))
                for _, _, stage, _, payload in jobs:
                    if stage == 'review':
                        self.assertEqual(after, payload['lesson']['steps'][0])
                        self.assertNotIn('5-1/s1', payload['screens'])
                        screen = payload['screens']['5-1/' + after['id']]
                    else:
                        packet = payload['questions']['5-1/' + after['id']]
                        self.assertEqual(selection['draft']['prompt'], packet['prompt'])
                        self.assertEqual(options, packet['options'])
                        screen = packet['screen']
                    self.assertEqual(self.screens['5-1/s1']['material']['rows'], screen['material']['rows'])
                    self.assertEqual(engine == 'codex', bool(screen['material']['selection']))
                    self.assertNotIn(original['instruction'], str(payload))

    def test_incomplete_revision_cannot_display_baseline_scores(self):
        source, _ = prepare(self.selection('1-1/s1'), self.lessons)
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            save(folder / 'sources.json', read(self.folder / 'sources.json'))
            save(folder / 'screens.json', self.screens)
            revision = folder / 'comparisons' / source['evaluationId']
            save(revision / 'revision.json', source)
            args = (folder, self.data['method'], self.lessons, self.balances)
            self.assertEqual({}, comparisons(*args, partial=True))
            with self.assertRaises(FileNotFoundError):
                comparisons(*args, partial=False)
            save(revision / 'review/claude.json', read(self.folder / 'review/claude-1-1.json'))
            with self.assertRaisesRegex(ValueError, '입력 자료가 다릅니다'):
                comparisons(*args, partial=True)

    def test_reassessment_preserves_baseline_and_evidence(self):
        self.assertEqual(
            Counter({engine: 120 for engine in MODELS}),
            Counter(t['engine'] for t in self.data['traces'] if t['stage'] == 'learner'),
        )
        self.assertTrue(all(i['key'].split('/')[1] == i['raw']['id'] for i in self.data['items']))
        for result in self.data['comparisons'].values():
            self.assertEqual(12, len(result['people']))
            self.assertEqual(24, sum(t['stage'] == 'learner' for t in result['traces']))
            for person in result['people'].values():
                for model in MODELS:
                    self.assertIn('learner', person[model])
