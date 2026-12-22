'use strict'
const $ = (id) => document.getElementById(id)
const runs = JSON.parse($('runs').textContent)
const engines = ['claude', 'codex']
const labels = {
  example: '수업 수정본',
  manual: '직접 편집',
  claude: 'Claude',
  codex: 'Codex',
  ANSWER: '독립 실습',
  QUIZ: '완료 퀴즈',
  INFO: '안내',
  ACTION: '따라 하기',
  blind: '독립 풀이',
  review: '수업 검토',
  learner: '첫 선택',
  retry: '힌트 후 재시도',
  draft: '수정안 작성',
  test: '백엔드 회귀',
}
const areas = {
  BASIC: '기본 용어',
  ORDER: '주문',
  SETTLEMENT: '결제',
  PORTFOLIO: '포트폴리오',
  CHART: '차트',
}
const colors = {
  유지: '#17a385',
  수정: '#efac46',
  교체: '#df6378',
  재검토: '#7663cb',
  미평가: '#ccd5e5',
}
const paths = {
  home: 'M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z',
  lesson: 'M3 4q5-2 9 1 4-3 9-1v15q-5-2-9 1-5-3-9-1z M12 5v15',
  question: 'M9 5H4v16h16V5h-5 M9 3h6v4H9z M8 12h8 M8 16h5',
  conflict: 'M4 7h16l-4-4 M20 17H4l4 4 M12 10v4',
  config: 'M12 3v4 M5 7h14v13H5z M9 12v1 M15 12v1 M10 16h4 M2 11v5 M22 11v5',
  group:
    'M15 21v-2a5 5 0 0 0-5-5H7a5 5 0 0 0-5 5v2 M12 7a3.5 3.5 0 1 1-7 0 3.5 3.5 0 0 1 7 0 M16 4a3.5 3.5 0 0 1 0 7 M18 14q4 1 4 7',
  rules:
    'M4 6h9 M17 6h3 M4 12h3 M11 12h9 M4 18h9 M17 18h3 M13 4v4h4V4z M7 10v4h4v-4z M13 16v4h4v-4z',
  runs: 'M3 11a9 9 0 1 1 2 7 M3 5v6h6 M12 7v5l3 2',
  concept: 'M12 3 2 8l10 5 10-5z M2 12l10 5 10-5 M2 16l10 5 10-5',
  recommend: 'M5 12l5 5L20 6 M4 21h16',
  changes: 'M4 4h6v16H4z M14 4h6v16h-6z',
  result: 'M4 20V10 M12 20V4 M20 20V14',
  git: 'M6 8v8 M18 9q0 5-9 6 M9 5a3 3 0 1 1-6 0 3 3 0 0 1 6 0 M21 6a3 3 0 1 1-6 0 3 3 0 0 1 6 0 M9 19a3 3 0 1 1-6 0 3 3 0 0 1 6 0',
  download: 'M12 3v12 M7 10l5 5 5-5 M4 16v5h16v-5',
  arrow: 'M5 12h14 M13 6l6 6-6 6',
  next: 'M9 6l6 6-6 6',
  link: 'M6 18 18 6 M6 6h12v12',
  close: 'M5 5l14 14 M5 19 19 5',
}
const pages = {
  home: '평가 개요',
  lesson: '수업별 평가',
  question: '문항별 평가',
  conflict: '의견 불일치',
  concept: '개념별 분석',
  result: '학습자별 결과',
  recommend: '추천·승인',
  changes: '수정 전후 비교',
  config: '에이전트 구성',
  group: '가상 학습자',
  rules: '평가 기준',
  runs: '실행 이력',
}
let db = runs.at(-1),
  page = 'home',
  current,
  filters = {}
const esc = (value) =>
  String(value ?? '').replace(
    /[&<>"']/g,
    (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c],
  )
const icon = (name) =>
  `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${paths[name]}"/></svg>`
const tag = (s, color = '') => `<span class="tag t${color}">${esc(s)}</span>`
const status = (s) => tag(s, { 유지: 'Green', 수정: 'Amber', 교체: 'Red', 재검토: 'Violet' }[s])
const link = (url, text) =>
  /^https:\/\//.test(url)
    ? `<a href="${esc(url)}" target="_blank" rel="noopener noreferrer">${esc(text)} ${icon('link')}</a>`
    : esc(text)
const pre = (data) =>
  `<pre>${esc(typeof data === 'string' ? data : JSON.stringify(data, null, 2))}</pre>`
const box = (html, cls = '') => `<section class="panel ${cls}">${html}</section>`
const row = (a, b) => `<div class="row">${a}${b}</div>`
const details = (title, html) => `<details><summary>${esc(title)}</summary>${html}</details>`
const title = (header, caption, extra = '') =>
  `<div class="title row"><div><h1>${esc(header)}</h1><p>${esc(caption)}</p></div>${extra}</div>`
const table = (cols, rows, cls = '') =>
  `<div class="scroll"><table class="${cls}"><thead><tr>${cols.map((c) => `<th>${esc(c)}</th>`).join('')}</tr></thead><tbody>${rows.join('')}</tbody></table>${rows.length ? '' : '<div class="empty">해당 기록이 없습니다.</div>'}</div>`
const tr = (cells, attrs = '') => `<tr ${attrs}>${cells.map((c) => `<td>${c}</td>`).join('')}</tr>`
const button = (text, attrs, cls = 'btn') => `<button class="${cls}" ${attrs}>${text}</button>`
const goto = (p, text = pages[p]) =>
  button(esc(text) + ' ' + icon('arrow'), `data-page="${p}"`, 'textlink')
const lesson = (code) => db.lessons.find((l) => l.code === code)
const item = (key) => db.items.find((i) => i.key === key)
const independent = () => db.items.filter((i) => i.packet)
const byLesson = (code) => db.items.filter((i) => i.lesson === code)
const conflicts = () =>
  db.items.filter((i) => i.flags.some((s) => s.includes('불일치') || s.includes('2점')))
const sum = (rev) => rev.scores.reduce((a, b) => a + b, 0)
const mark = (rev) =>
  rev?.scores.length ? `${status(rev.verdict)} <b>${sum(rev)}</b>` : rev ? '검토함' : '—'
const itemBtn = (i) => button(esc(i.key), `data-item="${i.key}"`, 'mono')
const total = (list, filter) => list.filter(filter).length
const fmtAnswer = (i, v) =>
  v == null
    ? '판단 보류'
    : i.packet?.options
      ? `${v}번 · ${i.packet.options[v - 1]}`
      : `${v}${i.packet?.unit || ''}`
const modelPair = (render) =>
  `<div class="duo">${engines.map((m) => box(`<h3>${labels[m]}</h3>` + render(m))).join('')}</div>`
const stat = (p, n, unit, name, hint, color) =>
  button(
    `<span class="badge t${color}">${icon(p)}</span><b>${esc(name)}</b><span class="number">${n}<em>${unit}</em></span><small>${esc(hint)}</small>`,
    `data-page="${p}" ${p === 'question' ? 'data-independent' : ''}`,
    'metric',
  )
function chrome() {
  const groups = { home: '검토 현황', concept: '분석', config: '평가 설계' }
  $('rail').innerHTML =
    `<div class="brand"><span class="logo"><i></i><i></i><i></i></span>Trade101</div><nav aria-label="주요 메뉴">${Object.entries(
      pages,
    )
      .map(
        ([p, name]) =>
          (groups[p] ? `<label>${groups[p]}</label>` : '') +
          button(
            icon(p) + name + (p === 'conflict' ? `<span>${conflicts().length}</span>` : ''),
            `data-page="${p}" ${p === page ? 'aria-current="page"' : ''}`,
            p === page ? 'on' : '',
          ),
      )
      .join('')}</nav>
    <footer><div>TEAM REVIEW · #184</div>${link('https://github.com/whoisyourbias/Trade101/issues/184', '문항 큐레이션 이슈')}${link('https://github.com/whoisyourbias/Trade101/pull/169#discussion_r4998407245', '검증 제안 원문')}</footer>`
  $('bar').innerHTML =
    `<span class="muted hide-sm">AI 튜터</span><span class="hide-sm">${icon('next')}</span><span class="crumb">${pages[page]}</span>
    <div class="actions"><span class="mono muted hide-sm">${icon('git')} ${db.manifest.commit.slice(0, 7)}</span>
    <select aria-label="평가 회차" id="run">${runs.map((r, i) => `<option value="${i}" ${r === db ? 'selected' : ''}>${esc(r.id)}</option>`).join('')}</select>${button(icon('download') + ' JSON', 'id="download" aria-label="평가 기록 JSON 저장"')}</div>`
}
function itemTable(list) {
  return table(
    ['문항 ID', '내용', '평가 개념', 'Claude', 'Codex', '종합 권고', '수정'],
    list.map((i) => {
      const v = selected()[i.key]
      if (v) {
        const r = currentRecord(v)?.after
        const busy = currentJob(i.key)?.id === v.id
        return tr(
          [
            editLink(i, i.key),
            `<div class="crop">${esc(v.draft.prompt)}</div><div class="status">${esc(draftLabel(v))} · 선택본</div>`,
            esc(db.concepts[i.concept].name),
            ...engines.map((m) => (r ? mark(r.reviews[m]) : '—')),
            busy ? tag('평가 중', 'Blue') : r ? status(r.decision) : tag('재평가 기록 없음'),
            editLink(i, '수정·비교'),
          ],
          `data-compare="${esc(i.key)}"`,
        )
      }
      return tr(
        [
          itemBtn(i),
          `<div class="crop">${esc(i.prompt)}</div><div class="status">${esc([labels[i.kind], ...i.flags].join(' · '))}</div>`,
          esc(db.concepts[i.concept].name),
          ...engines.map((m) => `<div class="nowrap">${mark(i.reviews[m])}</div>`),
          status(i.decision),
          i.packet ? editLink(i) : icon('next'),
        ],
        `data-item="${i.key}"`,
      )
    }),
  )
}
function overview() {
  const all = independent(),
    entries = Object.entries(colors).filter(([s]) => all.some((i) => i.decision === s))
  const count = (items, s) => total(items, (i) => i.decision === s)
  const legend = ([s, c]) => `<span><i class="dot" style="background:${c}"></i>${s}</span>`
  let end = 0
  const slices = entries.map(
    ([s, c]) => `${c} ${end}% ${(end += (100 * count(all, s)) / all.length)}%`,
  )
  const largest = Math.max(
    ...Object.keys(areas).map((id) => total(all, (i) => lesson(i.lesson).area === id)),
  )
  const priority = [...all].sort((a, b) => priorityScore(b) - priorityScore(a)).slice(0, 6)
  const solved = all.filter((i) => engines.every((m) => i.blind[m]?.answer === i.expected)).length
  return (
    title(
      '문항 큐레이션',
      'AI 튜터의 학습 목표와 실습·퀴즈가 맞는지 두 모델의 평가를 비교합니다.',
      '<div class="inline">' +
        (db.recommendations
          ? goto('recommend', '수정안 추천·승인')
          : goto('changes', '수정 전후 비교')) +
        (count(all, '수정')
          ? button(
              '수정 권고 ' + count(all, '수정') + '개 보기 ' + icon('arrow'),
              'data-revise',
              'btn primary',
            )
          : '') +
        '</div>',
    ) +
    `<div class="stats">${stat('lesson', db.lessons.length, '개', '전체 수업', '5개 영역 · 안내 및 주문 포함', 'Blue')}
    ${stat('question', all.length, '개', '독립 문항', '실습 61 · 완료 퀴즈 41', 'Green')}
    ${stat('concept', Object.keys(db.concepts).length, '개', '평가 개념', '수업과 개념 조합 33쌍', 'Violet')}
    ${stat('group', db.method.personas.length, '종', '가상 학습자', '오개념과 학습 과정 재현', 'Amber')}</div>
    <div class="cols block">${box(
      row('<h2>영역별 검토 현황</h2>', goto('lesson', '수업 보기')) +
        `<div class="chart">${Object.entries(areas)
          .map(([id, label]) => {
            const a = all.filter((i) => lesson(i.lesson).area === id)
            return button(
              `<label>${label}</label><span class="track">${entries.map(([s, c]) => `<span title="${s} ${count(a, s)}개" style="width:${(count(a, s) / largest) * 100}%;background:${c}"></span>`).join('')}</span><strong>${a.length}</strong>`,
              `data-area="${id}" aria-label="${label} ${a.length}개 문항"`,
              'area',
            )
          })
          .join('')}</div><div class="legend line">${entries.map(legend).join('')}</div>`,
    )}
      ${box(
        row(
          '<h2>문항별 권고</h2>',
          tag(`팀 확정 ${Object.keys(db.decisions).length}건`, 'Violet'),
        ) +
          `<div class="donut"><div class="ring" style="background:conic-gradient(${slices})"><div><strong>${all.length}</strong><small>독립 문항</small></div></div><div class="stack">${entries.map((e) => row(legend(e), `<strong>${count(all, e[0])}개</strong>`)).join('')}</div></div>
        <div class="line row"><small>두 모델 모두 정답표와 일치</small><b>${solved} / ${all.length}</b></div>`,
      )}</div>
    ${box(row('<h2>우선 검토 문항</h2>', goto('conflict', `의견 불일치 ${conflicts().length}건`)) + itemTable(priority), 'wide block')}
    <div class="mini block">중대 오류 지적, 원자료 검토 의견, 모델 간 차이와 낮은 점수 순으로 표시합니다. 안내 10개와 따라 하기 16개는 독립 평가에서 제외합니다.</div>`
  )
}
function priorityScore(i) {
  return (
    i.flags.reduce((a, f) => a + (f.includes('중대') ? 100 : f.includes('원자료') ? 60 : 30), 0) -
    engines.reduce((s, m) => s + (i.reviews[m] ? sum(i.reviews[m]) : 0), 0)
  )
}
function lessonsPage() {
  return (
    title('수업별 평가', '수업을 선택해 교육 목표, 선행 개념, 문항 순서와 원자료를 확인하세요.') +
    box(
      table(
        ['영역', '수업', '안내 · 주문', '실습 · 퀴즈', '재검토', '점검 상태', ''],
        db.lessons.map((l) => {
          const a = byLesson(l.code)
          const nums = ['INFO', 'ACTION', 'ANSWER', 'QUIZ'].map((k) =>
            total(a, (i) => i.kind === k),
          )
          return tr(
            [
              areas[l.area],
              button(
                `<span class="mono">${l.code}</span>　${esc(l.title)}`,
                `data-lesson="${l.code}"`,
                '',
              ),
              nums.slice(0, 2).join(' · '),
              nums.slice(2).join(' · '),
              countFlag(a),
              tag(`${Object.keys(l.report).length}/2 모델`, 'Blue'),
              icon('next'),
            ],
            `data-lesson="${l.code}"`,
          )
        }),
      ),
      'wide',
    )
  )
}
const countFlag = (a) => total(a, (i) => i.flags.length > 0)
function select(name, caption, values) {
  return `<select aria-label="${caption}" data-filter="${name}"><option value="">전체 ${caption}</option>${Object.entries(
    values,
  )
    .map(
      ([v, t]) =>
        `<option value="${esc(v)}" ${filters[name] === v ? 'selected' : ''}>${esc(t)}</option>`,
    )
    .join('')}</select>`
}
function questions() {
  const conflict = page === 'conflict'
  return (
    title(
      conflict ? '의견 불일치' : '문항별 평가',
      conflict
        ? '풀이 답안이나 등급이 다르거나 같은 평가 기준에서 2점 차이가 나는 문항입니다.'
        : '안내와 주문을 포함한 전체 단계에서 지문, 모델별 점수, 검토 근거를 검색합니다.',
    ) +
    box(
      `<div class="field"><input type="search" aria-label="문항 검색" placeholder="문항 ID, 지문, 근거 검색" value="${esc(filters.search)}">
    ${select('area', '영역', areas)}${select('kind', '유형', Object.fromEntries(['INFO', 'ACTION', 'ANSWER', 'QUIZ'].map((k) => [k, labels[k]])))}
    ${select('verdict', '권고', Object.fromEntries([...Object.keys(colors), '참고'].map((k) => [k, k])))}${button('초기화', 'data-page="' + page + '"')}</div>
    <div id="matching"></div>`,
      'wide',
    )
  )
}
function filterRows() {
  const list = (page === 'conflict' ? conflicts() : db.items).filter(
    (i) =>
      (!filters.independent || i.packet) &&
      (!filters.area || filters.area === lesson(i.lesson).area) &&
      (!filters.kind || filters.kind === i.kind) &&
      (!filters.verdict || filters.verdict === i.decision) &&
      (!filters.concept || i.concept === filters.concept) &&
      (!filters.search ||
        [
          i.key,
          i.prompt,
          selected()[i.key]?.draft.prompt,
          db.concepts[i.concept].name,
          lesson(i.lesson).title,
          ...i.flags,
          ...revisionList(i.key).map(([, c]) => c.after.key),
          JSON.stringify(i.reviews),
        ]
          .join(' ')
          .toLowerCase()
          .includes(filters.search.toLowerCase())),
  )
  $('matching').innerHTML =
    `<div style="padding:0 22px 14px">${filters.independent ? tag('독립 문항', 'Blue') : ''} ${filters.concept ? tag(db.concepts[filters.concept].name, 'Blue') : ''} <b>${list.length}건</b> <small>· 문항을 선택해 상세 근거 열기</small></div>` +
    itemTable(list)
}

function conceptPage() {
  return (
    title(
      '개념별 분석',
      '개념마다 독립 문항 3개와 완료 퀴즈 1개가 필요합니다. 문항 수를 누르면 해당 문제만 볼 수 있습니다.',
    ) +
    box(
      table(
        ['영역', '개념', '수업', '독립 실습', '퀴즈', '독립 합계', '최소 기준'],
        Object.values(db.concepts).map((c) => {
          const list = independent().filter((i) => i.concept === c.id)
          const n = total(list, (i) => i.kind === 'QUIZ')
          return tr([
            areas[c.area],
            `<b>${esc(c.name)}</b>`,
            [...new Set(list.map((i) => i.lesson))].join(' · '),
            list.length - n,
            n,
            button(list.length + '개 ' + icon('next'), `data-concept="${c.id}"`, 'textlink'),
            list.length < 3 || !n
              ? tag('미달', 'Red')
              : list.length === 3
                ? tag('최소 충족', 'Amber')
                : tag('충족', 'Green'),
          ])
        }),
      ),
      'wide',
    )
  )
}
function agentPage() {
  return (
    title(
      '에이전트 구성',
      '7개 역할을 독립 풀이, 가상 학습자, 수업 검토, 자동 검사로 나눴습니다. 역할을 열면 실제 지시문과 접근 범위를 볼 수 있습니다.',
    ) +
    `<div class="stack">${db.method.agents
      .map(([id, name, desc, stage]) => {
        const traces = db.traces.filter(
          (t) => t.stage === stage || (stage === 'learner' && t.stage === 'retry'),
        )
        const models = [...new Set(traces.flatMap((t) => t.model))]
        const scope = {
          review:
            '수업 원문, 정답·해설, 단계별 화면 자료, 진입 잔고, 10개 기준을 함께 검토합니다. A01·04·05·06을 수업당 모델별 한 번의 검토로 묶었습니다. 다른 모델의 응답은 제공하지 않습니다.',
          blind:
            '실습에는 지문과 앞 단계 지시문, 상단 시세, 계좌, 표의 단위와 선택 칸을 전달합니다. 차트는 화면의 수치표를 사용합니다. 퀴즈에는 수업명·질문·보기만 전달합니다.',
          learner:
            '12종 모두 독립 풀이와 같은 102개 문항과 화면 자료를 받습니다. 요청 하나에는 수업별 한 문항만 들어갑니다. 첫 답을 제출한 뒤 틀린 실습만 이전 답과 실제 첫 힌트를 포함해 새 세션에서 다시 묻습니다.',
          test: '정답표를 사용해 실제 서비스의 판정과 저장을 대조합니다. 자바 테스트에서 고정 경로를 재생합니다.',
        }
        return box(
          row(
            `<div class="inline">${tag(id, 'Blue')}<h2>${name}</h2></div>`,
            tag(
              stage === 'test' ? 'Java 17' : labels[stage],
              stage === 'review' ? 'Amber' : 'Green',
            ),
          ) +
            `<p class="space">${esc(desc)}</p><div class="inline space">${models.map((m) => tag(m + ' · high')).join('')}</div><div class="space muted">${esc(scope[stage])}</div>` +
            (stage === 'test'
              ? testSummary()
              : details(
                  '평가 지시문과 실제 호출 ' + traces.length + '건',
                  pre(db.method.prompts[stage]) + traceList(traces),
                )),
        )
      })
      .join('')}</div>`
  )
}
function testSummary() {
  return `<div class="line">${db.tests ? `<p>${esc(db.tests.summary)}</p>` : ''}${Object.entries(
    db.tests?.paths || {},
  )
    .map(([id, p]) => `<p><b>${id}</b>　${esc(p)}</p>`)
    .join('')}</div>`
}
function rulesPage() {
  return (
    title(
      '평가 기준',
      '문항별 10개 기준에 0~2점을 부여합니다. 안내와 따라 하기는 점수를 매기지 않고 검토 의견만 남깁니다.',
    ) +
    box(`<div class="inline">${status('유지')} 17~20점　${status('수정')} 13~16점　${status('교체')} 0~12점</div><p class="space">${status('재검토')}　두 모델의 답이나 등급이 다르거나, 기준별 2점 차이, 정답표 불일치, 중대 지적, 원자료 주의점이 하나라도 있는 경우입니다.</p>
    <p class="muted">종합 권고는 같은 등급을 받은 경우에만 해당 등급을 채택합니다. 중대 지적에는 오채점, 정답 누출, 자료 부족, 사실 오류와 복수 정답이 포함됩니다. AI의 지적은 팀 검토 전입니다.</p>`) +
    box(
      table(
        ['기준', '0점', '1점', '2점'],
        db.method.rubric.map((r) => tr(r.map(esc))),
      ),
      'wide block',
    ) +
    box(
      `<h2>금융 자료와 가상 거래 가정</h2><p class="muted">거래소 상세 페이지 일부는 직접 접속이 제한되어 검색 색인과 대체 자료를 대조했습니다. 항목을 열면 확인 범위를 볼 수 있습니다.</p><br>` +
        db.sources
          .map((s) =>
            details(
              s.id + ' · ' + s.title,
              `<p>${esc(s.finding)}</p><p>${link(s.url, '원자료')} · ${esc(s.checked)}</p>`,
            ),
          )
          .join(''),
      'block',
    )
  )
}
function personaStats(id, m) {
  const r = db.people[id]?.[m]
  if (!r) return '미실행'
  const keys = Object.keys(r.learner)
  const n = total(keys, (k) => r.learner[k].answer === item(k).expected)
  const corrected = total(Object.keys(r.retry || {}), (k) => r.retry[k].answer === item(k).expected)
  return `첫 정답 ${n}/${keys.length} · 재시도 ${r.retry ? corrected + '/' + Object.keys(r.retry).length : '없음'}`
}
function learnerSummary(i, m) {
  const entries = Object.values(db.people)
    .map((p) => p[m])
    .filter((p) => p?.learner?.[i.key])
  const first = total(entries, (p) => p.learner[i.key].answer === i.expected)
  const tries = entries.filter((p) => p.retry?.[i.key])
  const again = total(tries, (p) => p.retry[i.key].answer === i.expected)
  return { n: entries.length, first, retry: tries.length, again }
}
function difficult() {
  const rows = independent()
    .map((i) => {
      const stats = engines.map((m) => learnerSummary(i, m))
      const misses = stats.reduce((n, s) => n + s.n - s.first, 0)
      return { i, stats, misses }
    })
    .filter((row) => row.misses)
    .sort((a, b) => b.misses - a.misses)
  return box(
    '<h2>첫 오답이 나온 문항</h2><p class="muted space">두 모델의 오답 합계 순입니다. 문항을 열면 프로필별 첫 선택과 재시도 근거를 볼 수 있습니다. 학습자 모의 풀이 결과는 문항 등급에 합산하지 않습니다.</p><br>' +
      table(
        ['문항', '개념', 'Claude 오답', 'Codex 오답', '오답 합계', '검토'],
        rows.map(({ i, stats, misses }) =>
          tr([
            button(i.key, `data-answers="${i.key}"`, 'mono'),
            esc(db.concepts[i.concept].name),
            ...stats.map((s) => `${s.n - s.first} / ${s.n}`),
            misses,
            status(i.decision),
          ]),
        ),
      ),
    'block',
  )
}
function peoplePage(result) {
  const people = db.method.personas
  if (result)
    return (
      title(
        '학습자별 결과',
        '12종에 각 102문항을 배정하고 저장된 응답만 집계합니다. 첫 정답과 힌트 후 정답을 따로 집계합니다. 실습 오답만 재시도하며, 퀴즈는 한 번만 제출합니다.',
      ) +
      box(
        table(
          ['프로필', '가상 학습자', 'Claude', 'Codex', '근거'],
          people.map(([id, name]) =>
            tr([
              tag(id, 'Blue'),
              esc(name),
              ...engines.map((m) => personaStats(id, m)),
              button('결과 보기 ' + icon('next'), `data-person="${id}"`, 'textlink'),
            ]),
          ),
        ),
        'wide',
      ) +
      box(
        '<h2>고정 이력으로 검증한 학습 과정</h2><p class="muted">별도 Java 테스트가 18개 수업의 제출 및 저장 과정을 재현합니다. 모델별 모의 풀이와 분리해 집계합니다.</p>' +
          testSummary(),
        'block',
      ) +
      difficult()
    )
  return (
    title(
      '가상 학습자',
      '12개 프로필을 선택하면 참여 문항, 모델별 선택 근거와 실제 힌트를 볼 수 있습니다.',
      goto('result', '결과 비교'),
    ) +
    `<div class="grid">${people
      .map(([id, name, profile, goal, keys]) =>
        button(
          row(tag(id, 'Blue'), icon('next')) +
            `<h2>${esc(name)}</h2><p>${esc(profile)}</p><p class="muted">${esc(goal)}</p><div class="line inline">${tag('전체 102문항', 'Blue')}${tag('우선 관찰 ' + keys.length + '개')}</div>`,
          `data-person="${id}"`,
          'panel person',
        ),
      )
      .join('')}</div>`
  )
}
function attempts(pid, key) {
  const i = item(key)
  return `<div class="stack">${row(`<div class="inline">${itemBtn(i)} ${tag(labels[i.kind])}</div>`, button(pid + ' · ' + esc(db.method.personas.find((p) => p[0] === pid)[1]), `data-person="${pid}" data-view="${i.lesson}"`, 'textlink'))}
    <h3>${esc(i.prompt)}</h3>${modelPair((m) => {
      const record = db.people[pid]?.[m],
        first = record?.learner[key],
        again = record?.retry?.[key]
      if (!first) return '미실행'
      const attempt = (answer, title) =>
        `<p class="${answer.answer === i.expected ? 'result' : 'bad'}">${title} · ${answer.answer === i.expected ? '정답' : '오답'}　${esc(fmtAnswer(i, answer.answer))}</p><p>${esc(answer.evidence)}</p>`
      return (
        attempt(first, '첫 선택') +
        (again
          ? `<div class="tip space"><b>첫 힌트</b>${esc(i.feedback.incorrect)}</div><div class="line">${attempt(again, '재시도')}</div>`
          : '')
      )
    })}</div>`
}
function personDetail(pid, filter = 'priority') {
  const [, name, profile, goal, keys] = db.method.personas.find((p) => p[0] === pid)
  const fixed = db.tests?.paths[pid]
  const options = [
    ['priority', '우선 관찰'],
    ['wrong', '첫 오답'],
    ['retry', '재시도'],
    ...db.lessons.map((l) => [l.code, l.code]),
  ]
  const matches = independent().filter((i) => {
    if (filter === 'priority') return keys.includes(i.key)
    if (filter === 'wrong')
      return engines.some((m) => {
        const a = db.people[pid]?.[m]?.learner?.[i.key]
        return a && a.answer !== i.expected
      })
    if (filter === 'retry') return engines.some((m) => db.people[pid]?.[m]?.retry?.[i.key])
    return i.lesson === filter
  })
  const controls = options
    .map(([v, label]) =>
      button(
        label,
        `data-person="${pid}" data-view="${v}" aria-pressed="${filter === v}"`,
        filter === v ? 'btn primary' : 'btn',
      ),
    )
    .join('')
  return popup(
    pid + ' · ' + name,
    [],
    box(
      `<p>${esc(profile)}</p><p><b>관찰 목표</b>　${esc(goal)}</p>` +
        (fixed ? `<p><b>고정 이력 검사</b>　${esc(fixed)}</p>` : '') +
        `<p class="muted">모의 풀이 결과는 실제 학습자 성과와 다를 수 있습니다.</p>
    <div class="line inline wrap">${controls}</div><p class="space">${matches.length}개 문항 · 첫 오답과 재시도는 어느 한 모델이라도 해당하는 문항입니다.</p>`,
    ) + matches.map((i) => box(attempts(pid, i.key), 'block')).join(''),
  )
}
function traceList(list) {
  return table(
    ['작업', '모델', '세션 시작 · KST', '소요', '출력 토큰', '상세'],
    list.map((t) =>
      tr([
        `${labels[t.stage]} ${esc(t.id)}`,
        esc(t.model.join(', ')),
        esc(new Date(t.at).toLocaleString('ko-KR', { timeZone: 'Asia/Seoul' })),
        `${t.seconds}초`,
        t.tokens.output_tokens.toLocaleString(),
        button('열기', `data-trace="${db.traces.indexOf(t)}"`, 'textlink'),
      ]),
    ),
  )
}
function runPage() {
  return (
    title('실행 이력', '모델별 실행 메타데이터와 입력 해시를 보존합니다. 날짜는 한국 시간입니다.') +
    box(`<h2>${esc(db.id)} · 유효 응답 ${db.traces.length}건</h2><p class="space">${link('https://github.com/whoisyourbias/Trade101/tree/' + db.manifest.commit, db.manifest.commit)}</p>
      <p class="muted">Claude Code ${db.manifest.claude} · Codex CLI ${db.manifest.codex} · 평가 기준 v${db.manifest.method}</p>
      <p class="muted">Claude는 응답의 모델 ID를, Codex는 CLI에 지정한 모델 ID를 기록했습니다. 토큰 집계 방식은 제공자별로 다릅니다.</p>
      <p>${esc(db.manifest.collectionNote)}</p>`) +
    box(traceList([...db.traces].sort((a, b) => b.at.localeCompare(a.at))), 'wide block')
  )
}
/*RECOMMEND*/
/*EDITOR*/
function changesPage() {
  const older = runs[runs.indexOf(db) - 1]
  const changed = older
    ? db.items.filter((i) => {
        const old = older.items.find((o) => o.key === i.key)
        return (
          !old ||
          old.prompt !== i.prompt ||
          old.decision !== i.decision ||
          JSON.stringify(old.packet) !== JSON.stringify(i.packet)
        )
      })
    : []
  return (
    comparisonPage() +
    (older ? box(details(older.id + ' → ' + db.id, itemTable(changed)), 'block') : '')
  )
}

function popup(name, tabs, body, tab = 0, extra = '') {
  const dialog = $('detail')
  dialog.innerHTML = `<div class="dhead">${row(`<h2 id="dt">${esc(name)}</h2>`, button(icon('close'), 'aria-label="닫기" data-close', 'close'))}
    ${extra}<div class="tabs">${tabs.map((s, n) => button(esc(s), `data-tab="${n}" aria-pressed="${n === tab}"`, n === tab ? 'on' : '')).join('')}</div></div><div class="dbody">${body}</div>`
  if (!dialog.open) dialog.showModal()
  dialog.scrollTop = 0
  const selected = dialog.querySelector('.tabs .on') || dialog.querySelector('.close')
  if (selected) {
    selected.focus({ preventScroll: true })
    selected.scrollIntoView({ block: 'nearest', inline: 'nearest' })
  }
}
function sources(l) {
  return box(
    `<h3>원자료 대조</h3><p>${esc(l.source.check || '대조 전')}</p><br>` +
      db.sources
        .filter((s) => l.source.refs?.includes(s.id))
        .map((s) =>
          details(
            s.id + ' · ' + s.title,
            `<p>${esc(s.finding)}</p><p>${link(s.url, '원자료 보기')} · ${esc(s.checked)}</p>`,
          ),
        )
        .join('') +
      details('수업 원본 SHA-256', pre(l.hash)),
  )
}
function lessonDetail(code) {
  const l = lesson(code)
  const rows = byLesson(code)
  popup(
    `${code}　${l.title}`,
    [],
    `<div class="stack">${box(row(tag(areas[l.area], 'Blue'), link(l.url, '수업 원본')) + `<p class="space">${esc(l.description)}</p>`)}
  ${modelPair((m) => {
    const r = l.report[m]
    return r
      ? `<h4>학습 목표</h4><p>${esc(r.goal)}</p><h4>먼저 설명할 내용</h4><p>${esc(r.teach)}</p><h4>실습과 퀴즈 연결</h4><p>${esc(r.flow)}</p>`
      : '미평가'
  })}${box('<h3>수업 진행 순서</h3>' + itemTable(rows), 'wide')}${sources(l)}</div>`,
  )
}
function decisionSteps(i) {
  if (!i.packet) return ''
  const solved = engines
    .map((m) => `${labels[m]} ${i.blind[m]?.answer === i.expected ? '일치' : '확인 필요'}`)
    .join(' · ')
  const grades = engines
    .map((m) => {
      const r = i.reviews[m]
      return labels[m] + ' ' + (r ? sum(r) + '점 → ' + r.verdict : '미평가')
    })
    .join(' · ')
  const why =
    i.decision === '미평가'
      ? '모델별 평가가 모두 있어야 종합할 수 있습니다.'
      : i.flags.length
        ? i.flags.join(' · ')
        : '두 등급 일치, 추가 지적 없음'
  return details(
    '종합 권고가 나온 과정',
    `<ol><li>정답표를 가린 풀이와 등록 답 비교　${esc(solved)}</li>
    <li>10개 기준의 점수를 더해 등급 결정　${esc(grades)}</li>
    <li>모델 간 차이와 원자료 지적 확인　${esc(why)}</li>
    <li>종합 권고　${status(i.decision)}　모의 학습자 결과는 별도 참고 자료입니다.</li></ol>`,
  )
}
function reasonPanel(i) {
  const decision = db.decisions[i.key]
  const desc =
    i.decision === '미평가'
      ? '완료한 모델의 검토 결과만 표시합니다. 두 모델의 종합 권고는 미평가입니다.'
      : i.flags.length
        ? '아래 항목이 하나 이상 감지되어 자동 권고를 보류했습니다. 두 모델의 점수와 원자료를 함께 확인하세요.'
        : i.decision === '참고'
          ? '안내와 따라 하기에는 점수를 매기지 않습니다. 각 모델이 설명의 목적과 다음 단계 연결을 확인했습니다.'
          : `두 모델 모두 ${i.decision} 구간에 해당합니다. 점수표에 적용한 기준과 감점 사유를 확인할 수 있습니다.`
  const tab = (n, txt) => button(txt + ' ' + icon('next'), `data-tab="${n}"`, 'textlink')
  return `<div class="stack">${box(
    row(
      `<div class="inline">${status(i.decision)}<b>종합 권고</b>${tag(decision ? '팀 확정 · ' + decision.verdict : '팀 확정 전')}</div>`,
      '<div class="inline">' +
        tab(5, '전달 자료 확인') +
        tab(1, '점수 확인') +
        (i.packet ? editLink(i) : '') +
        '</div>',
    ) +
      `${pricesView(i)}<p class="call">${esc(i.prompt)}</p>${materialView(i)}${accountView(i)}<p>${esc(desc)}</p>${decision ? `<div class="tip space">${link(decision.reference, '팀 합의')}　${esc(decision.reason)}</div>` : ''}<div class="inline space">${i.flags.map((f) => tag(f, 'Amber')).join('')}</div>` +
      i.issues.map((f) => `<div class="tip space"><b>원자료 검토</b>${esc(f)}</div>`).join('') +
      (i.packet
        ? `<div class="line">${row(`<b>등록 정답　${esc(fmtAnswer(i, i.expected))}</b>`, tab(2, '보기별 근거'))}<p class="muted space">${esc(i.feedback?.correct || i.explanation)}</p>${decisionSteps(i)}</div>`
        : ''),
  )}
    ${modelPair((m) => {
      const r = i.reviews[m]
      if (!r) return '미평가'
      return `${row(`<span>모델 권고</span>`, mark(r))}<h4>판단 근거와 반례</h4><p>${esc(r.risk)}</p><h4>권고 이유와 조치</h4><p>${esc(r.change)}</p>`
    })}
    ${box(
      row(
        '<b>수업의 다른 문항과 비교</b>',
        button('수업 분석 ' + icon('arrow'), `data-lesson="${i.lesson}"`, 'textlink'),
      ) +
        `<div class="inline space">${byLesson(i.lesson)
          .map((t) => button(t.id, `data-item="${t.key}"`, t === i ? 'btn primary' : 'btn'))
          .join('')}</div>`,
    )}</div>`
}
function scorePanel(i) {
  const single = !i.packet
  const rubric = single ? [['설계 적합성']] : db.method.rubric
  return (
    `<div class="tip">` +
    (single
      ? '안내와 따라 하기는 전달 목적만 검토합니다.'
      : '기준별 0~2점 합계로 등급을 정합니다. 17점 이상 유지, 13~16점 수정, 12점 이하 교체입니다. 두 모델의 점수가 2점 차이 나는 기준은 강조됩니다.') +
    `</div>` +
    box(
      table(
        ['기준', 'Claude', 'Codex'],
        rubric
          .map(([name, ...levels], n) => {
            const diff = Math.abs(i.reviews.claude?.scores[n] - i.reviews.codex?.scores[n]) === 2
            return tr(
              [
                `<b>${esc(name)}</b>`,
                ...engines.map((m) => {
                  const r = i.reviews[m]
                  return r
                    ? `${single ? '' : `<div class="inline">${tag(r.scores[n] + '점', ['Red', 'Amber', 'Green'][r.scores[n]])}<small>${esc(levels[r.scores[n]])}</small></div>`}<p class="space">${esc(r.reasons[n])}</p>`
                    : '—'
                }),
              ],
              diff ? 'class="diff"' : '',
            )
          })
          .concat([tr(['합계', ...engines.map((m) => mark(i.reviews[m]))])]),
        'detailtable',
      ),
      'wide block',
    )
  )
}
function blindPanel(i) {
  if (!i.packet)
    return box(
      `<h3>${labels[i.kind]}</h3>${pricesView(i)}<p>${esc(i.prompt)}</p>${accountView(i)}<p class="muted">독립 풀이 대상에서 제외합니다.</p>` +
        (i.solution ? pre(i.solution) : ''),
    )
  const options = i.packet.options || []
  return `<div class="stack">${box(
    `${pricesView(i)}<h3>${esc(i.prompt)}</h3>${materialView(i)}${accountView(i)}` +
      options
        .map(
          (s, n) =>
            `<div class="opt ${i.expected === n + 1 ? 'right' : ''}">${n + 1}. ${esc(s)}${i.expected === n + 1 ? '　✓ 등록 정답' : ''}</div>`,
        )
        .join('') +
      `<p class="space"><b>등록 답</b>　${esc(fmtAnswer(i, i.expected))}</p>` +
      details('풀이자에게 전달된 원본 자료', pre(i.packet)),
  )}
    ${modelPair((m) => {
      const b = i.blind[m]
      if (!b) return '미실행'
      return (
        `<b>${b.answer === i.expected ? tag('일치', 'Green') : tag('불일치', 'Red')}　${esc(fmtAnswer(i, b.answer))}</b><p class="space">${esc(b.evidence)}</p>` +
        b.alternatives
          .map(
            (r, n) =>
              `<div class="opt ${b.answer === n + 1 ? 'right' : ''}">${n + 1}. ${esc(r)}</div>`,
          )
          .join('')
      )
    })}
    ${box('<h3>회원에게 보이는 피드백</h3>' + (i.feedback ? `<p><b>첫 단서</b>　${esc(i.feedback.incorrect)}</p><p><b>정답</b>　${esc(i.feedback.correct)}</p><p><b>기회 소진</b>　${esc(i.feedback.exhausted)}</p>` : esc(i.explanation)))}</div>`
}
function inputLog(i) {
  const traces = db.traces.filter(
    (t) => t.keys.includes(i.key) || (t.stage === 'review' && t.id === i.lesson),
  )
  const scope =
    i.kind === 'QUIZ'
      ? '퀴즈에는 수업명·질문·보기만 제공합니다. 실습 시세와 계좌는 제외합니다.'
      : i.packet
        ? '실습에는 제출 직전의 종목 시세·계좌·자료와 앞선 단계 지시문을 제공합니다. 차트는 함께 표시된 수치표로 전달합니다.'
        : '안내와 따라 하기는 수업 검토자만 확인합니다.'
  const stages = i.packet ? ['review', 'blind', 'learner', 'retry', 'draft'] : ['review']
  const rows = stages.map((stage) =>
    tr([
      labels[stage],
      ...engines.map((m) =>
        String(traces.filter((t) => t.stage === stage && t.engine === m).length),
      ),
    ]),
  )
  const info = i.packet
    ? '독립 풀이와 가상 학습자에게 정답과 해설을 가립니다. 실습 재시도에만 첫 답과 오답 힌트를 붙입니다. 수업 검토자와 수정안 작성자는 채점 기준도 확인합니다.'
    : ''
  return box(
    `<h3>이 문항을 포함한 호출 ${traces.length}건</h3><p class="space">${scope} ${info}</p>` +
      table(['역할', ...engines.map((m) => labels[m])], rows) +
      details(
        i.packet ? '첫 풀이에 전달한 이 문항의 JSON' : '검토에 사용한 화면 자료',
        pre(i.packet || i.screen),
      ) +
      `<p class="muted space">저장된 입력 해시와 대조한 결과입니다. 아래에서 호출을 열면 지시문과 전체 입력을 볼 수 있습니다.</p>` +
      traceList(traces),
    'wide',
  )
}
function judgement(key, tab = 0) {
  current = key
  const i = item(key),
    l = lesson(i.lesson)
  const ids = db.method.personas
    .filter((p) => engines.some((m) => db.people[p[0]]?.[m]?.learner?.[key]))
    .map((p) => p[0])
  const tabs = [
    '판정 근거',
    '점수 비교',
    '독립 풀이',
    `가상 학습자 ${ids.length}`,
    '원문·출처',
    '입력·실행 기록',
  ]
  let body
  if (tab === 0) body = reasonPanel(i)
  if (tab === 1) body = scorePanel(i)
  if (tab === 2) body = blindPanel(i)
  if (tab === 3)
    body = ids.length
      ? `<div class="stack">${modelPair((m) => {
          const s = learnerSummary(i, m)
          return `<p>첫 정답 ${s.first}/${s.n}　${s.retry ? '힌트 후 정답 ' + s.again + '/' + s.retry : i.kind === 'QUIZ' ? '퀴즈는 한 번만 제출' : '재시도 없음'}</p>`
        })}${ids.map((pid) => box(attempts(pid, key))).join('')}</div>`
      : box('안내와 따라 하기는 독립 풀이 대상에서 제외합니다.')
  if (tab === 4)
    body = `<div class="stack">${box(
      row('<b>원문과 채점 근거</b>', link(i.url, 'GitHub 원문')) +
        `<p class="call">${esc(i.prompt)}</p>` +
        pre(i.raw) +
        (i.packet ? details('독립 풀이에 제공한 자료', pre(i.packet)) : ''),
    )}${sources(l)}</div>`
  if (tab === 5) {
    body = inputLog(i)
    if (page !== 'changes') history.replaceState(null, '', '#inputs/' + key)
  } else if (location.hash.startsWith('#inputs/'))
    history.replaceState(null, '', location.pathname + location.search)
  popup(
    `${i.key}　${l.title}`,
    tabs,
    body,
    tab,
    `<div class="inline space">${tag(labels[i.kind])}${tag(db.concepts[i.concept].name, 'Blue')}${status(i.decision)}</div>`,
  )
}
function render(p, options = {}) {
  if ($('detail').open) $('detail').close()
  $('detail').replaceChildren()
  if (p !== 'changes' && location.hash.startsWith('#changes'))
    history.replaceState(null, '', location.pathname + location.search)
  if (p === 'recommend')
    history.replaceState(null, '', shortlist === 'all' ? '#recommend' : '#recommend/' + shortlist)
  else if (shortlistRoute.test(location.hash))
    history.replaceState(null, '', location.pathname + location.search)
  page = p
  filters = options
  chrome()
  $('content').innerHTML = {
    home: overview,
    lesson: lessonsPage,
    question: questions,
    conflict: questions,
    config: agentPage,
    rules: rulesPage,
    runs: runPage,
    concept: conceptPage,
    result: () => peoplePage(true),
    group: () => peoplePage(false),
    changes: changesPage,
    recommend: recommendationsPage,
  }[p]()
  if (db.manifest.snapshot && ['home', 'question', 'changes', 'result', 'runs'].includes(p)) {
    $('content').insertAdjacentHTML(
      'afterbegin',
      `<div class="tip" role="status"><b>평가 범위</b>　${esc(db.manifest.snapshot.note)}</div>`,
    )
  } else if (db.partial) {
    const finished = db.items.filter((i) => i.decision !== '미평가').length
    $('content').insertAdjacentHTML(
      'afterbegin',
      `<div class="tip" role="status"><b>평가 진행 중 · ${finished}/${db.items.length}개 검토 완료</b>　응답이 확인된 기록만 표시합니다. 새로고침하면 최신 기록을 볼 수 있습니다.</div>`,
    )
  }
  if (p === 'changes') updateComparisonLink()
  if ($('matching')) filterRows()
  window.scrollTo(0, 0)
}
function openTrace(t) {
  const input = db.inputs[t.hash]
  const split = input.lastIndexOf('\n')
  const prompt = input.slice(0, split)
  const payload = JSON.parse(input.slice(split + 1))
  const keys = t.stage === 'review' ? byLesson(t.id).map((i) => i.key) : t.keys
  popup(
    labels[t.stage] + ' · ' + labels[t.engine] + ' · ' + t.id,
    [],
    box(`<h3>지시문</h3>${pre(prompt)}<h4>문항과 결과</h4>
    <div class="inline space">${keys.map((k) => itemBtn(item(k))).join('')}</div><h4>실행 메타데이터</h4>${pre(t)}${details('전달한 자료 펼치기', pre(payload))}${details('실제 전달한 입력 전문 · SHA-256 대조', pre(input))}`),
  )
}
document.addEventListener('click', (e) => {
  const el = e.target.closest('button,tr[data-item],tr[data-lesson]')
  if (!el) return
  const d = el.dataset
  if (d.page) render(d.page, d.independent !== undefined ? { independent: true } : {})
  if (d.area) render('question', { area: d.area, independent: true })
  if (d.concept) render('question', { concept: d.concept, independent: true })
  if (d.person) personDetail(d.person, d.view)
  if (d.lesson) lessonDetail(d.lesson)
  if (d.item) judgement(d.item)
  if (d.answers) judgement(d.answers, 3)
  if (d.tab !== undefined) judgement(current, Number(d.tab))
  if (d.trace !== undefined) openTrace(db.traces[Number(d.trace)])
  if (d.close !== undefined) $('detail').close()
  if (el.id === 'download') {
    const a = document.createElement('a')
    a.href = URL.createObjectURL(
      new Blob([JSON.stringify(db, null, 2)], { type: 'application/json' }),
    )
    a.download = 'trade101-' + db.id + '.json'
    a.click()
    setTimeout(() => URL.revokeObjectURL(a.href), 1500)
  }
})
document.addEventListener('input', (e) => {
  if (e.target.type === 'search') {
    filters.search = e.target.value
    filterRows()
  }
})
document.addEventListener('change', (e) => {
  if (e.target.id === 'run') {
    db = runs[e.target.value]
    activeVersion = null
    editFilter = liveMessage = ''
    if (page === 'changes') loadComparison()
    else render(page)
    void refreshJobs()
  }
  const f = e.target.dataset.filter
  if (f) {
    filters[f] = e.target.value
    if (f === 'kind') filters.independent = false
    filterRows()
  }
})
function loadPage() {
  const recommendations = location.hash.match(shortlistRoute)
  if (recommendations) {
    shortlist = recommendations[1] || 'all'
    return render('recommend')
  }
  const match = location.hash.match(/^#inputs\/([^/]+\/[^/]+)$/)
  if (match && item(match[1])) {
    render('question')
    judgement(match[1], 5)
    return
  }
  loadComparison()
}
$('detail').addEventListener('close', () => {
  if (!$('detail').open && location.hash.startsWith('#inputs/'))
    history.replaceState(null, '', location.pathname + location.search)
})
window.addEventListener('hashchange', loadPage)
loadPage()
void refreshJobs()
