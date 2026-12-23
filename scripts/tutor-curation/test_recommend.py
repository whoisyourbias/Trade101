"""추천과 승인 시점의 경계와 점수 비교를 검증한다."""

import unittest
from copy import deepcopy

from approve import prepare_approved, preserve_applied
from compare import edit, replace_one
from recommend import applied_versions, choose
from run import DOC, load_source, read


def scored(claude, codex, flags=(), decision='유지'):
    def rubric(n):
        return {'scores': [2] * (n // 2) + ([1] if n % 2 else []) + [0] * (10 - (n + 1) // 2)}

    return {
        'reviews': {'claude': rubric(claude), 'codex': rubric(codex)},
        'flags': list(flags),
        'decision': decision,
    }


def compare(original, *items):
    alternatives = {
        m: {'after': v, 'evaluationId': m + '-example'}
        for m, v in zip(('claude', 'codex'), items, strict=False)
    }
    return choose(original, alternatives)


class RecommendationTest(unittest.TestCase):
    def test_lower_score_precedes_total_and_tie_requires_human_review(self):
        old = scored(10, 11)
        self.assertEqual('codex', compare(old, scored(17, 20), scored(18, 18))['choice'])
        self.assertEqual('claude', compare(old, scored(18, 20), scored(19, 18))['choice'])
        self.assertEqual('동점 검토', compare(old, scored(17, 18), scored(18, 17))['label'])
        self.assertEqual(1, compare(old, scored(20, 20))['priority'])
        self.assertEqual(2, compare(scored(11, 14, decision='재검토'), scored(19, 19))['priority'])
        self.assertEqual(3, compare(scored(13, 15, decision='수정'), scored(19, 19))['priority'])

    def test_no_recommendation_with_disagreement_regression_or_missing_review(self):
        for after in [scored(16, 20), scored(20, 18), scored(20, 20, ['정답표 대조 필요'])]:
            result = compare(scored(11, 19), after)
            self.assertEqual('재작성', result['label'])
            self.assertIsNone(result['choice'])
        waiting = compare(scored(11, 14), scored(20, 20), scored(20, 20, ['Claude 검토 대기'], '평가 대기'))
        self.assertEqual('평가 대기', waiting['label'])
        self.assertIsNone(waiting['choice'])

    def test_pending_learner_answers_do_not_change_quality_ranking(self):
        best = {**scored(20, 19), 'learnerPending': ['Claude 첫 답 0/12', 'Codex 재시도 1건 대기']}
        self.assertEqual('claude', compare(scored(11, 14), best, scored(18, 18))['choice'])


class ApprovalTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = DOC / 'runs/2026-12-22-v2'
        cls.manifest = read(cls.folder / 'manifest.json')
        cls.lessons, _ = load_source(cls.manifest['commit'])

    def setUp(self):
        draft = read(self.folder / 'drafts/claude/1-1.json')['output']['1-1/s1']
        after = edit(self.lessons['1-1']['steps'][0], draft, 's1-r000000000001')
        record = {
            'before': '1-1/s1',
            'after': {'raw': after, 'decision': '유지', 'flags': []},
            'lessonHash': 'abc',
        }
        self.data = {'manifest': self.manifest, 'id': self.folder.name, 'comparisons': {'v1': record}}
        self.row = {
            'version': 'v1',
            'before': '1-1/s1',
            'after': deepcopy(after),
            'lessonHash': 'abc',
            'confirmed': True,
        }
        self.request = {'run': self.folder.name, 'commit': self.manifest['commit'], 'approved': [self.row]}

    def test_apply_only_changes_approved_step_and_preserves_original(self):
        result = prepare_approved(self.request, self.data, self.lessons)
        self.assertEqual(['1-1'], list(result))
        self.assertEqual(self.row['after'], result['1-1']['steps'][0])
        self.assertEqual(self.lessons['1-1']['steps'][1:], result['1-1']['steps'][1:])
        self.assertEqual('s1', self.lessons['1-1']['steps'][0]['id'])

    def test_followup_keeps_verified_steps_and_rejects_unrelated_edits(self):
        original = self.lessons['1-1']
        self.data['recommendations'] = {'1-1/s1': {'label': 'Claude', 'versions': {'claude': 'v1'}}}
        prior = deepcopy(prepare_approved(self.request, self.data, self.lessons)['1-1'])
        self.assertEqual({'1-1/s1': 'v1'}, applied_versions(self.data, {'1-1': prior}))
        quiz = {**original['quiz']['questions'][0], 'id': 'q1-r000000000002'}
        self.data['comparisons']['v2'] = {'after': {'raw': quiz}}
        revised = replace_one(original, '1-1/q1', quiz)
        requested = {'1-1/q1': 'v2'}

        combined = preserve_applied(self.data, original, prior, revised, requested)
        self.assertEqual(prior['steps'], combined['steps'])
        self.assertEqual(revised['quiz'], combined['quiz'])
        self.assertEqual(combined, preserve_applied(self.data, original, combined, revised, requested))
        with self.assertRaisesRegex(ValueError, '다른 버전'):
            preserve_applied(self.data, original, prior, revised, {'1-1/s1': 'other'})
        prior['steps'][0]['instruction'] += ' 추가 편집'
        self.assertEqual({}, applied_versions(self.data, {'1-1': prior}))
        with self.assertRaisesRegex(ValueError, '수업 파일이 변경'):
            preserve_applied(self.data, original, prior, revised, requested)

    def test_pending_or_flagged_version_is_not_an_applied_approval(self):
        prior = prepare_approved(self.request, self.data, self.lessons)
        self.data['recommendations'] = {'1-1/s1': {'label': '평가 대기', 'versions': {'claude': 'v1'}}}
        self.assertEqual({}, applied_versions(self.data, prior))
        self.data['recommendations']['1-1/s1']['label'] = '재작성'
        self.data['comparisons']['v1']['after']['flags'] = ['중대 오류 지적']
        self.assertEqual({}, applied_versions(self.data, prior))

    def test_followup_recognizes_reassessed_version_outside_cross_candidates(self):
        prior = prepare_approved(self.request, self.data, self.lessons)
        self.data['comparisons']['v1']['reviewScope'] = 'item'
        self.data['recommendations'] = {'1-1/s1': {'label': '재작성', 'versions': {}}}
        self.assertEqual({'1-1/s1': 'v1'}, applied_versions(self.data, prior))
        self.data['comparisons']['v1']['after']['flags'] = ['풀이 불일치']
        self.assertEqual({}, applied_versions(self.data, prior))

    def test_cross_approval_waits_for_other_candidate_but_not_learners(self):
        self.data['comparisons']['v1']['cross'] = True
        self.data['comparisons']['v1']['after']['learnerPending'] = ['Claude 첫 답 0/12']
        self.data['recommendations'] = {'1-1/s1': {'label': '평가 대기'}}
        with self.assertRaisesRegex(ValueError, '다른 수정안 평가 대기'):
            prepare_approved(self.request, self.data, self.lessons)
        self.data['recommendations']['1-1/s1']['label'] = 'Claude'
        self.assertIn('1-1', prepare_approved(self.request, self.data, self.lessons))

    def test_rejects_unapproved_duplicate_stale_or_modified_item(self):
        for change in ({'confirmed': False}, {'lessonHash': 'old'}, {'before': '1-1/q1'}, {'after': {}}):
            body = {**self.request, 'approved': [{**self.row, **change}]}
            with self.assertRaises(ValueError):
                prepare_approved(body, self.data, self.lessons)
        for rows in [[], [self.row, self.row]]:
            with self.assertRaises(ValueError):
                prepare_approved({**self.request, 'approved': rows}, self.data, self.lessons)
        for decision in ['평가 대기', '교체', '수정', '재검토']:
            self.data['comparisons']['v1']['after']['decision'] = decision
            with self.assertRaises(ValueError):
                prepare_approved(self.request, self.data, self.lessons)
