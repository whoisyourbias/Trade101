"""저장된 첫 회차와 평가 도구의 경계를 외부 호출 없이 검사한다."""

import unittest
from collections import Counter
from pathlib import Path
from tempfile import TemporaryDirectory

from compile import decide, verdict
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
        cls.folder = DOC / 'runs/2026-12-22-v1'
        cls.method = read(cls.folder / 'method.json')
        cls.portfolio = read(cls.folder / 'portfolio.json')
        cls.lessons, _ = load_source(read(cls.folder / 'manifest.json')['commit'])
        cls.packets, cls.answers = present(cls.lessons, cls.portfolio)

    def batches(self, stage):
        return jobs(stage, self.folder, self.method, self.lessons, self.portfolio, 'codex')

    def test_blind_payload_excludes_keys_and_feedback(self):
        hidden = {
            'answerId',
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
        self.assertEqual(19, sum('balance' in v for v in self.packets.values()))

    def test_each_person_receives_each_question_once(self):
        assignments = {p[0]: [] for p in self.method['personas']}
        for stage in ('learner', 'cover', 'matrix'):
            for batch, payload in self.batches(stage):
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
