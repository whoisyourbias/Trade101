const { test } = require('node:test')
const assert = require('node:assert/strict')
const { classify, synchronize } = require('./metadata.cjs')

function fixture(item = {}, linked = [], referenced = []) {
  const calls = []
  const api = async (method, path, body) => {
    calls.push({ method, path, body })
    if (method === 'GET' && path === '/repos/o/r/issues/1') {
      return { title: 'chore: 설정', labels: [], milestone: null, type: null, ...item }
    }
    if (path === '/graphql') return { data: { repository: { pullRequest: {
      closingIssuesReferences: { nodes: linked.map(issue => ({ number: issue.number,
        repository: { nameWithOwner: issue.repository ?? 'o/r' } })) },
    } } } }
    if (method === 'GET' && path.includes('/issues/')) {
      const issue = [...linked, ...referenced].find(issue => path.endsWith(`/${issue.number}`))
      if (!issue) throw new Error('HTTP 404')
      return issue
    }
    if (method === 'GET' && path.includes('/milestones')) return [{ title: '최종발표', number: 1 }]
    return {}
  }
  return { calls, run: (isPr = false) => synchronize({ api, owner: 'o', repo: 'r', number: 1, isPr }) }
}

test('여섯 제목 유형을 분류하고 잘못된 제목·shell 입력은 거절한다', () => {
  for (const key of ['feat', 'fix', 'docs', 'chore', 'refactor', 'test']) {
    assert.equal(classify(`${key}: 요약`).key, key)
  }
  for (const title of ['feat: ', '잘못된 제목', '$(echo injection)', 'feat:제목']) assert.equal(classify(title), null)
})

test('API로 생성한 이슈에도 타입과 기본 마일스톤을 설정한다', async () => {
  const f = fixture({ title: 'feat: 종목 조회' })
  await f.run()
  assert.deepEqual(f.calls.find(c => c.method === 'PATCH').body, { milestone: 1, type: 'Feature' })
  assert.deepEqual(f.calls.find(c => c.path.endsWith('/labels')).body.labels, ['type:feat', 'enhancement'])
})

test('수동으로 지정한 타입·마일스톤과 무관한 라벨을 보존한다', async () => {
  const f = fixture({ milestone: { number: 8 }, type: { name: 'Task' }, labels: [{ name: 'help wanted' }] })
  await f.run()
  assert.equal(f.calls.some(c => c.method === 'PATCH'), false)
  assert.equal(f.calls.some(c => c.method === 'DELETE'), false)
  assert.equal(f.calls.some(c => c.method === 'PUT'), false)
})

test('제목 유형 변경 시 이전 type 라벨만 제거한다', async () => {
  const f = fixture({ title: 'fix: 오류', labels: [{ name: 'type:feat' }, { name: 'help wanted' }] })
  await f.run()
  assert.deepEqual(f.calls.filter(c => c.method === 'DELETE').map(c => c.path),
    ['/repos/o/r/issues/1/labels/type%3Afeat'])
  assert.equal(f.calls.find(c => c.method === 'PATCH').body.type, 'Bug')
})

test('PR은 같은 저장소 연결 이슈의 라벨과 마일스톤을 상속하며 Issue Type은 쓰지 않는다', async () => {
  const f = fixture({}, [{ number: 2, labels: [{ name: 'documentation' }, { name: 'type:docs' }], milestone: { number: 7 } },
    { number: 3, repository: 'other/r', labels: [{ name: 'bug' }], milestone: { number: 9 } }])
  await f.run(true)
  assert.deepEqual(f.calls.find(c => c.method === 'PATCH').body, { milestone: 7 })
  assert.deepEqual(f.calls.find(c => c.path.endsWith('/labels')).body.labels, ['type:chore', 'documentation'])
  assert.equal(f.calls.some(c => c.path.endsWith('/issues/3')), false)
})

test('연결 이슈가 없는 PR은 변경 전에 실패한다', async () => {
  const f = fixture()
  await assert.rejects(f.run(true), /Closes/)
  assert.equal(f.calls.some(c => c.method === 'PATCH' || c.path.endsWith('/labels')), false)
})

test('Ref와 Refs만 있어도 같은 저장소 이슈에서 메타데이터를 상속한다', async () => {
  const f = fixture({ body: 'Ref #2\r\nRefs: #3\r\n<!--\nRefs #99\n-->' }, [], [
    { number: 2, labels: [{ name: 'documentation' }], milestone: { number: 7 } },
    { number: 3, labels: [{ name: 'bug' }], milestone: { number: 7 } },
  ])
  await f.run(true)
  assert.deepEqual(f.calls.find(c => c.method === 'PATCH').body, { milestone: 7 })
  assert.deepEqual(f.calls.find(c => c.path.endsWith('/labels')).body.labels,
    ['type:chore', 'documentation', 'bug'])
})

test('종료 연결과 본문 참조가 겹치면 이슈를 한 번만 가져온다', async () => {
  const f = fixture({ body: 'Refs #2' }, [{ number: 2, labels: [] }])
  await f.run(true)
  assert.equal(f.calls.filter(c => c.path.endsWith('/issues/2')).length, 1)
})

test('존재하지 않는 번호나 PR 번호로는 이슈 참조 검사를 통과할 수 없다', async () => {
  for (const [referenced, error] of [[[], /HTTP 404/], [[{ number: 2, pull_request: {} }], /PR입니다/]]) {
    const f = fixture({ body: 'Refs #2' }, [], referenced)
    await assert.rejects(f.run(true), error)
    assert.equal(f.calls.some(c => c.method === 'PATCH' || c.path.endsWith('/labels')), false)
  }
})

test('연결 이슈의 마일스톤이 다르면 임의 선택하지 않는다', async () => {
  const f = fixture({}, [
    { number: 2, labels: [], milestone: { number: 1 } },
    { number: 3, labels: [], milestone: { number: 2 } },
  ])
  await assert.rejects(f.run(true), /마일스톤이 다릅니다/)
  assert.equal(f.calls.some(c => c.method === 'PATCH'), false)
})

test('알 수 없는 제목은 메타데이터를 변경하지 않는다', async () => {
  const f = fixture({ title: '알 수 없음' })
  await assert.rejects(f.run(), /제목/)
  assert.equal(f.calls.length, 1)
})
