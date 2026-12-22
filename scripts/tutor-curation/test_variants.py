"""예시 행 변경, 실제 보이는 입력, 수정안 격리를 외부 호출 없이 확인한다."""

import unittest
from copy import deepcopy
from unittest.mock import patch

from compare import edit, remap_screens
from cross import attach, evaluation_jobs, packets_for
from drafts import validate_draft
from run import DOC, load_source, read
from serve import Evaluations, SelectionMismatch, prepare


class VariantTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = DOC / 'runs/2026-12-22-v2'
        cls.commit = read(cls.folder / 'manifest.json')['commit']
        cls.lessons, _ = load_source(cls.commit)
        cls.screens = read(cls.folder / 'screens.json')
        cls.balances = read(cls.folder / 'portfolio.json')
        cls.method = read(cls.folder / 'method.json')
        cls.original = cls.lessons['1-1']['steps'][0]

    def setUp(self):
        self.draft = {
            'prompt': '시세표를 보고 2주의 현재 가치를 고르세요.',
            'rows': [{'id': 'r1', 'price': 12300, 'previousClose': 12000, 'changeRate': 2.5}],
            'options': ['24,000원', '24,600원', '12,300원', '12,000원'],
            'answer': 2,
            'hint': '한 주의 현재 가격을 확인하세요.',
            'explanation': '12,300원인 두 주의 가치는 24,600원입니다.',
            'note': '표의 숫자를 상단 가격과 구분했습니다.',
        }
        self.req = {'before': '1-1/s1', 'draft': self.draft, 'engine': 'claude', 'id': 's1-r000000000001'}
        self.view = {
            **self.screens['1-1/s1']['material'],
            'selection': [],
            'rows': [['12,300원', '12,000원', '2.5%']],
        }

    def test_material_change_requires_reextraction_and_bound_screen(self):
        source, _ = prepare(self.req, self.lessons)
        with self.assertRaises(ValueError):
            remap_screens(source, self.screens)
        attach(source, self.view)
        remapped = remap_screens(source, self.screens)
        self.assertNotIn('1-1/s1', remapped)
        self.assertEqual(remapped['1-1/' + self.req['id']]['material'], self.view)
        self.assertEqual(10000, self.original['material']['data']['rows'][0]['price'])
        source['materialView']['rows'][0][0] = '9,000원'
        with self.assertRaises(ValueError):
            remap_screens(source, self.screens)

    def test_invalid_rows_and_live_account_edits_are_rejected(self):
        for patch_row in [
            {'id': 'other'},
            {'price': False},
            {'changeRate': 3.1},
            {'extra': 'unknown'},
            {'price': 0},
        ]:
            rows = [{**self.draft['rows'][0], **patch_row}]
            with self.subTest(change=patch_row), self.assertRaises(ValueError):
                validate_draft(self.original, {**self.draft, 'rows': rows})
        for raw in [self.lessons['1-1']['quiz']['questions'][0], self.lessons['1-1']['steps'][3]]:
            with self.assertRaises(ValueError):
                validate_draft(raw, self.draft)
        with self.assertRaises(ValueError):
            validate_draft(self.original, {**self.draft, 'options': [], 'answer': None})

    def test_cross_evaluation_sends_each_replacement_without_other_answer_or_author(self):
        variants = {}
        for n, engine in enumerate(['claude', 'codex']):
            selection = {**self.req, 'engine': engine, 'id': 's1-r' + str(n) * 12}
            version, _ = prepare(selection, self.lessons)
            attach(version, self.view)
            variants[engine] = version
        packets = packets_for(variants, self.lessons, self.balances, self.screens)
        args = self.method, self.lessons, self.balances, self.screens, variants, packets
        for stage, count in [('review', 4), ('blind', 4), ('learner', 48)]:
            tasks = list(evaluation_jobs(self.folder, stage, *args))
            self.assertEqual(count, len(tasks))
            for *_, payload in tasks:
                if stage == 'review':
                    target = payload['variants']['s1']
                    self.assertEqual(self.view, target['screen']['material'])
                    self.assertEqual(self.draft['rows'], target['after']['material']['data']['rows'])
                    continue
                self.assertEqual(1, len(payload['questions']))
                packet = next(iter(payload['questions'].values()))
                self.assertEqual({'screen', 'prompt', 'options', 'title'}, set(packet))
                self.assertEqual(self.view, packet['screen']['material'])
                self.assertEqual(self.screens['1-1/s1']['account'], packet['screen']['account'])

    def test_screen_mismatch_prevents_paid_evaluation(self):
        item = {
            **self.req,
            'after': edit(self.original, self.draft, self.req['id']),
            'materialView': deepcopy(self.screens['1-1/s1']['material']),
        }
        body = {'run': self.folder.name, 'commit': self.commit, 'items': [item]}
        pool = Evaluations(1)
        self.addCleanup(pool.queue.shutdown)
        with (
            patch('serve.render_materials', return_value={'1-1/s1': self.view}),
            patch.object(pool.queue, 'submit') as submit,
        ):
            with self.assertRaises(SelectionMismatch):
                pool.submit(body)
            submit.assert_not_called()
            item['materialView'] = self.view
            pool.submit(body)
            self.assertEqual(self.view, submit.call_args.args[-1]['materialView'])
