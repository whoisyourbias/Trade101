const fs = require('node:fs')
const config = require('../metadata.json')

function classify(title) {
  const key = /^(feat|fix|docs|chore|refactor|test):\s+\S/.exec(title)?.[1]
  return key ? { key, ...config.types[key] } : null
}

async function synchronize({ api, owner, repo, number, isPr }) {
  const base = `/repos/${owner}/${repo}`
  const item = await api('GET', `${base}/issues/${number}`)
  const kind = classify(item.title)
  if (!kind) throw new Error('제목은 feat/fix/docs/chore/refactor/test: 요약 형식이어야 합니다.')
  const linked = []
  if (isPr) {
    const result = await api('POST', '/graphql', {
      query: `query($owner:String!,$repo:String!,$number:Int!) {
        repository(owner:$owner,name:$repo) { pullRequest(number:$number) {
          closingIssuesReferences(first:100) { nodes { number repository { nameWithOwner } } }
        } }
      }`,
      variables: { owner, repo, number },
    })
    const issueNumbers = new Set()
    for (const issue of result.data.repository.pullRequest.closingIssuesReferences.nodes) {
      if (issue.repository.nameWithOwner.toLowerCase() === `${owner}/${repo}`.toLowerCase()) {
        issueNumbers.add(String(issue.number))
      }
    }
    const body = (item.body ?? '').replace(/<!--[\s\S]*?-->/g, '')
    for (const match of body.matchAll(/^[ \t]*refs?:?[ \t]+#([1-9]\d*)[ \t]*\r?$/gim)) {
      issueNumbers.add(match[1])
    }
    for (const issueNumber of issueNumbers) {
      const issue = await api('GET', `${base}/issues/${issueNumber}`)
      if (issue.pull_request) throw new Error(`#${issueNumber}은 PR입니다. 이슈 번호를 입력하세요.`)
      linked.push(issue)
    }
    if (!linked.length) throw new Error('같은 저장소의 이슈를 Closes #번호로 연결하거나 Refs #번호로 참조하세요.')
  }
  const wanted = new Set([
    `type:${kind.key}`, ...kind.labels,
    ...linked.flatMap(issue => issue.labels.map(label => label.name)).filter(name => !name.startsWith('type:')),
  ])
  // 라벨 전체를 교체하지 않아 사용자가 지정한 라벨을 보존한다.
  await api('POST', `${base}/issues/${number}/labels`, { labels: [...wanted] })
  for (const label of item.labels) {
    if (/^type:(feat|fix|docs|chore|refactor|test)$/.test(label.name) && !wanted.has(label.name)) {
      await api('DELETE', `${base}/issues/${number}/labels/${encodeURIComponent(label.name)}`)
    }
  }
  const patch = {}
  if (!item.milestone) {
    const milestones = [...new Set(linked.map(issue => issue.milestone?.number).filter(Boolean))]
    if (milestones.length > 1) throw new Error('연결 이슈의 마일스톤이 다릅니다. PR 마일스톤을 직접 지정하세요.')
    if (milestones.length) patch.milestone = milestones[0]
    else {
      const open = await api('GET', `${base}/milestones?state=open&per_page=100`)
      const milestone = open.find(value => value.title === config.milestone)
      if (!milestone) throw new Error(`열린 마일스톤 '${config.milestone}'을 찾을 수 없습니다.`)
      patch.milestone = milestone.number
    }
  }
  if (!isPr && !item.type) patch.type = kind.issueType
  if (Object.keys(patch).length) await api('PATCH', `${base}/issues/${number}`, patch)
}

function createApi(token) {
  if (!token) throw new Error('GH_TOKEN이 필요합니다.')
  return async (method, path, body) => {
    const response = await fetch(`https://api.github.com${path}`, {
      method,
      headers: {
        Authorization: `Bearer ${token}`, Accept: 'application/vnd.github+json',
        'X-GitHub-Api-Version': '2022-11-28', 'Content-Type': 'application/json',
      },
      body: body ? JSON.stringify(body) : undefined,
    })
    if (!response.ok) throw new Error(`${method} ${path}: HTTP ${response.status}`)
    if (response.status === 204) return null
    const result = await response.json()
    if (result.errors) throw new Error(`GraphQL: ${result.errors.map(error => error.message).join('; ')}`)
    return result
  }
}

if (require.main === module) {
  const event = JSON.parse(fs.readFileSync(process.env.GITHUB_EVENT_PATH, 'utf8'))
  const [owner, repo] = process.env.GITHUB_REPOSITORY.split('/')
  synchronize({ api: createApi(process.env.GH_TOKEN), owner, repo,
    number: event.issue?.number ?? event.pull_request?.number,
    isPr: Boolean(event.pull_request),
  }).catch(error => { console.error(error.message); process.exitCode = 1 })
}

module.exports = { classify, synchronize, createApi }
