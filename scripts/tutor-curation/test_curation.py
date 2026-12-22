"""저장된 평가 회차와 평가 도구의 경계를 외부 호출 없이 검사한다."""

import json
import unittest
from collections import Counter
from copy import deepcopy
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch

from compile import assemble, decide, verdict
from run import (
    DOC,
    MODELS,
    collect,
    jobs,
    load_source,
    present,
    read,
    retry_questions,
    save,
    validate,
)


class CurationTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = DOC / 'runs/2026-12-22-v2'
        cls.method = read(cls.folder / 'method.json')
        cls.portfolio = read(cls.folder / 'portfolio.json')
        cls.lessons, _ = load_source(read(cls.folder / 'manifest.json')['commit'])
        cls.screens = read(cls.folder / 'screens.json')
        cls.packets, cls.answers = present(cls.lessons, cls.portfolio, cls.screens)

    def batches(self, stage):
        return jobs(stage, self.folder, self.method, self.lessons, self.portfolio, 'codex')

    def test_blind_payload_excludes_keys_and_feedback(self):
        hidden = {
            'answerId',
            'id',
            'rowId',
            'answerSpec',
            'feedback',
            'solution',
            'expected',
            'explanation',
            'choiceId',
            'targetId',
            'hint',
            'previous',
        }

        def check(value):
            if isinstance(value, dict):
                self.assertFalse(hidden.intersection(value))
                for child in value.values():
                    check(child)
            elif isinstance(value, list):
                for child in value:
                    check(child)

        received = []
        for _, payload in self.batches('blind'):
            check(payload)
            questions = payload['questions']
            self.assertEqual(len(questions), len({k.split('/')[0] for k in questions}))
            received.extend(questions)
            for packet in questions.values():
                self.assertTrue(all(isinstance(o, str) for o in packet.get('options', [])))
        self.assertCountEqual(received, self.packets.keys())
        self.assertEqual(102, len(received))
        self.assertEqual(394, sum(len(v.get('options', [])) for v in self.packets.values()))
        self.assertEqual(
            19,
            sum(
                v['screen']['material']['source'] == '내 가상 계좌'
                for v in self.packets.values()
                if 'screen' in v
            ),
        )

    def test_first_quote_matches_visible_order_and_grading(self):
        q = self.packets['1-1/s1']
        self.assertNotIn('prior', q)
        self.assertEqual([['가상전자', '10,000원']], q['screen']['prices'])
        self.assertIn(['주문 가능액', '100,000원'], q['screen']['account']['fields'])
        m = q['screen']['material']
        self.assertEqual(['현재가', '전일 종가', '등락률'], m['headers'])
        self.assertEqual([['10,000원', '9,800원', '2.04%']], m['rows'])
        self.assertEqual([2, 1, 3], [s['option'] for s in m['selection']])
        self.assertEqual(self.answers['1-1/s1'], m['selection'][0]['option'])
        self.assertEqual('현재가', q['options'][m['selection'][0]['option'] - 1])

    def test_incomplete_or_ambiguous_display_fails_before_grading(self):
        for prop, bad in [('selection', []), ('rows', []), ('headers', ['일부 열'])]:
            screens = deepcopy(self.screens)
            screens['1-1/s1']['material'][prop] = bad
            with self.assertRaises(ValueError):
                present(self.lessons, self.portfolio, screens)

    def test_all_recorded_prompts_match_screen_and_quiz_boundaries(self):
        data = assemble(self.folder)
        for engine in MODELS:
            counts = Counter()
            for t in data['traces']:
                if t['engine'] != engine:
                    continue
                stage = t['stage']
                prompt = data['inputs'][t['hash']]
                received = json.loads(prompt.rsplit('\n', 1)[1])
                if stage == 'review':
                    for k, screen in received['screens'].items():
                        self.assertEqual(self.screens[k], screen)
                        counts['review'] += 1
                    continue
                keys = received['questions']
                if stage == 'draft':
                    for key, q in keys.items():
                        self.assertEqual(self.screens.get(key), q.get('screen'))
                        counts['draft'] += 1
                    continue
                self.assertEqual(len(keys), len({k.split('/')[0] for k in keys}))
                for key, q in keys.items():
                    if key in self.screens:
                        self.assertEqual(self.screens[key], q['screen'])
                        self.assertEqual(stage == 'retry', 'hint' in q)
                        self.assertEqual(stage == 'retry', 'previous' in q)
                        counts[stage] += 1
                    else:
                        self.assertEqual({'title', 'prompt', 'options'}, set(q))
                        self.assertNotEqual('retry', stage)
                        counts[stage + 'Quiz'] += 1
            actual = [
                counts[k]
                for k in ('review', 'blind', 'blindQuiz', 'learner', 'learnerQuiz', 'retry', 'draft')
            ]
            retries = sum(len(person[engine].get('retry', {})) for person in data['people'].values())
            drafts = sum(engine in models for models in data['drafts'].values())
            self.assertEqual([87, 61, 41, 732, 492, retries, drafts], actual, engine)

        self.assertNotIn('snapshot', data['manifest'])
        for item in data['items']:
            self.assertCountEqual(MODELS, item['reviews'], item['key'])
            self.assertNotEqual('미평가', item['decision'], item['key'])

    def test_both_models_retry_every_missed_practice_and_no_quiz(self):
        data = assemble(self.folder)
        for pid, person in data['people'].items():
            for engine in MODELS:
                with self.subTest(pid=pid, engine=engine):
                    attempts = person[engine]
                    self.assertCountEqual(self.packets.keys(), attempts['learner'])
                    wrong = {
                        key
                        for key, result in attempts['learner'].items()
                        if key in self.screens and result['answer'] != self.answers[key]
                    }
                    self.assertEqual(wrong, set(attempts.get('retry', {})))

    def test_each_person_receives_each_question_once(self):
        assignments = {p[0]: [] for p in self.method['personas']}
        for batch, payload in self.batches('learner'):
            assignments[batch.split('-')[0]].extend(payload['questions'])
        self.assertEqual(12, len(assignments))
        for keys in assignments.values():
            self.assertEqual(Counter(keys), Counter(self.packets.keys()))

    def test_retry_uses_first_hint_only_for_incorrect_practice(self):
        packets = {k: self.packets[k] for k in ('1-1/s1', '1-1/s2', '1-1/q1', '3-1/b')}
        first = {k: {'answer': None} for k in packets}
        first['1-1/s2']['answer'] = self.answers['1-1/s2']
        retry = retry_questions(self.lessons, packets, self.answers, first)
        self.assertEqual({'1-1/s1', '3-1/b'}, set(retry))
        expected_hint = self.lessons['1-1']['steps'][0]['feedback']['incorrect']
        self.assertEqual(
            {'previous': first['1-1/s1'], 'hint': expected_hint, **packets['1-1/s1']}, retry['1-1/s1']
        )

    def test_missing_option_reason_or_out_of_range_answer_fails(self):
        payload = {'questions': {'a': {'options': ['첫째', '둘째']}}}
        for answer, reasons in [(1, ['근거']), (3, ['선택', '배제']), (1, ['선택', ''])]:
            with self.assertRaises(ValueError):
                validate(
                    'blind', payload, {'a': {'answer': answer, 'evidence': '비교', 'alternatives': reasons}}
                )

    def test_different_prompt_cannot_reuse_a_saved_record(self):
        with TemporaryDirectory() as tmp:
            path = Path(tmp) / 'saved.json'
            save(path, {'engine': 'claude', 'hash': '다른 입력'})
            with self.assertRaises(ValueError):
                collect((path, 'claude', 'blind', self.method, {}))

    def test_quota_error_stops_only_this_provider_until_batch_resumes(self):
        with (
            TemporaryDirectory() as tmp,
            patch('run.invoke', side_effect=ValueError('usage_limit_reached')) as call,
        ):
            limits = set()
            for n in range(2):
                job = (Path(tmp) / f'{n}.json', 'claude', 'blind', self.method, {})
                self.assertFalse(collect(job, limits))
                self.assertFalse(job[0].exists())
            self.assertEqual({'claude'}, limits)
            call.assert_called_once()

    def test_verdict_boundaries(self):
        for n, label in [(0, '교체'), (12, '교체'), (13, '수정'), (16, '수정'), (17, '유지'), (20, '유지')]:
            self.assertEqual(label, verdict({'scores': [min(2, max(0, n - i * 2)) for i in range(10)]}))
        self.assertEqual('참고', verdict({'scores': []}))

    def test_exceptions_override_a_high_total(self):
        reviews = {m: {'scores': [2] * 10, 'critical': False} for m in MODELS}
        answers = {m: {'answer': 1} for m in MODELS}
        self.assertEqual('유지', decide(reviews, answers, 1, [])[0])
        self.assertEqual('재검토', decide(reviews, answers, 2, [])[0])
        self.assertEqual('재검토', decide(reviews, answers, 1, ['원자료'])[0])
        self.assertEqual('미평가', decide(reviews, {}, 1, [])[0])
        reviews['codex']['critical'] = True
        self.assertEqual('재검토', decide(reviews, answers, 1, [])[0])
        reviews['codex']['critical'] = False
        reviews['codex']['scores'][0] = 0
        self.assertEqual(('재검토', ['기준별 2점 차이']), decide(reviews, answers, 1, []))
        reviews['codex']['scores'][1] = 0
        self.assertIn('판정 불일치', decide(reviews, answers, 1, [])[1])
