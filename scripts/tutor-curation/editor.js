const evaluationToken = document.querySelector('meta[name=evaluation]')?.content
const editCache = new Map()
let editKey,
  editMode,
  activeVersion,
  jobList = [],
  jobTimer,
  editFilter = '',
  liveMessage = ''
const revisionList = (key) =>
  Object.entries(db.comparisons)
    .filter(([, c]) => c.before === key)
    .reverse()
const draftCache = () => {
  const key = 'trade101:selection:' + db.id + ':' + db.manifest.commit
  if (!editCache.has(key)) {
    const state = {}
    try {
      const local = JSON.parse(localStorage.getItem(key) || '{}')
      for (const value of Object.values(local))
        if (validSelection(value)) state[value.before] = value
    } catch {}
    editCache.set(key, state)
  }
  return { key, saved: editCache.get(key) }
}
const selected = () => draftCache().saved
function persist() {
  const { key, saved } = draftCache()
  try {
    localStorage.setItem(key, JSON.stringify(saved))
    return '이 브라우저에 저장했습니다.'
  } catch {
    return '브라우저 저장소가 차단되어 탭을 닫기 전에 선택본 JSON을 저장하세요.'
  }
}
function asDraft(raw) {
  const spec = raw.answerSpec || raw
  const choices = spec.choices || []
  return {
    prompt: raw.instruction || raw.question,
    options: choices.map((o) => o.text),
    answer: choices.length
      ? choices.findIndex((o) => o.id === (raw.answerId || raw.expected?.choiceId)) + 1
      : null,
    hint: raw.feedback?.incorrect || '',
    explanation: raw.explanation || raw.feedback?.correct,
    exhausted: raw.feedback?.exhausted || '',
    note: '직접 수정한 문항입니다.',
  }
}
function proposed(i, mode) {
  if (mode === 'saved') return selected()[i.key]
  const result = db.comparisons[mode]
  if (result)
    return {
      before: i.key,
      id: result.after.raw.id,
      engine: result.engine || 'example',
      draft: result.draft || {
        ...asDraft(result.after.raw),
        note: '수업 변경 커밋 ' + result.commit.slice(0, 8) + '에서 가져온 예시입니다.',
      },
    }
  const proposal = db.drafts[i.key]?.[mode]
  if (proposal) return { before: i.key, engine: mode, draft: proposal.value }
  return { before: i.key, engine: 'manual', draft: asDraft(i.raw) }
}
function revisedRaw(i, v) {
  const raw = structuredClone(i.raw),
    d = v.draft
  raw.id = v.id
  const choices = d.options.map((text, n) => ({ id: 'abcd'[n], text }))
  if (i.kind === 'QUIZ')
    return {
      ...raw,
      question: d.prompt,
      choices,
      answerId: choices[d.answer - 1].id,
      explanation: d.explanation,
    }
  raw.instruction = d.prompt
  if (choices.length) {
    raw.answerSpec = { type: 'CHOICE', choices }
    raw.expected = { choiceId: choices[d.answer - 1].id }
  }
  raw.feedback = {
    correct: d.explanation,
    incorrect: d.hint,
    exhausted: d.exhausted || d.explanation,
  }
  return raw
}
function asItem(i, v) {
  const d = v.draft
  return {
    ...i,
    key: v.id ? i.lesson + '/' + v.id : '초안',
    raw: revisedRaw(i, v),
    prompt: d.prompt,
    packet: d.options.length ? { ...i.packet, options: d.options } : i.packet,
    expected: d.answer ?? i.expected,
    feedback:
      i.kind === 'QUIZ'
        ? null
        : { correct: d.explanation, incorrect: d.hint, exhausted: d.exhausted || d.explanation },
    explanation: d.explanation,
  }
}
function selectEdit(key, mode) {
  editKey = key
  const i = item(key)
  if (!i?.packet) return
  const saved = selected()[key]
  const history = revisionList(key)
  const latest = history.find(([, r]) => r.after.raw.id === saved?.id)
  editMode =
    mode ||
    (saved ? latest?.[0] || 'saved' : history[0]?.[0]) ||
    Object.keys(db.drafts[key] || {})[0] ||
    'manual'
  activeVersion = structuredClone(proposed(i, editMode))
}
function editLink(i, caption = '수정·비교') {
  return button(esc(caption) + ' ' + icon('next'), `data-compare="${esc(i.key)}"`, 'textlink')
}
function editOptions() {
  return independent().filter(
    (i) =>
      !editFilter ||
      i.decision === editFilter ||
      (editFilter === 'saved' && selected()[i.key]) ||
      (editFilter === 'evaluated' && revisionList(i.key).length),
  )
}
function editNavigation() {
  const i = item(editKey),
    options = editOptions()
  const selectOptions = options
    .map(
      (o) =>
        `<option value="${esc(o.key)}" ${i === o ? 'selected' : ''}>${selected()[o.key] ? '✓ ' : ''}${esc(o.key)}　${o.decision} · ${esc(o.prompt.slice(0, 45))}</option>`,
    )
    .join('')
  return `<div class="row worknav">
  <select id="edit-filter" aria-label="권고별 문항">${Object.entries({
    '': '전체 문항',
    수정: '수정 권고',
    교체: '교체 권고',
    재검토: '재검토',
    saved: '선택한 문항',
    evaluated: '재평가 완료',
  })
    .map(([v, name]) => {
      const n =
        v === 'saved'
          ? Object.keys(selected()).length
          : v === 'evaluated'
            ? new Set(Object.values(db.comparisons).map((r) => r.before)).size
            : independent().filter((o) => !v || o.decision === v).length
      return `<option value="${v}" ${editFilter === v ? 'selected' : ''} ${n ? '' : 'disabled'}>${name} ${n}</option>`
    })
    .join('')}</select>
  <select id="edit-item" aria-label="비교 문항">${selectOptions}</select>
  <div class="inline">${button('이전', 'data-step="-1"')}${button('다음', 'data-step="1"')}</div>
  ${editLinkToOriginal(i)}</div>`
}
function editLinkToOriginal(i) {
  return button('기존 판정 ' + icon('next'), `data-item="${esc(i.key)}"`, 'textlink')
}
function materialView(i) {
  const a = i.packet,
    rows = a.rows
  if (!rows) return a.balance ? balanceView(a.balance) : ''
  if (i.raw.material?.kind !== 'CANDLE') return details('공통 자료 보기', materialTable(rows))
  const min = Math.min(...rows.map((r) => r.low)),
    max = Math.max(...rows.map((r) => r.high))
  const y = (n) => 8 + (71 * (max - n)) / (max - min || 1)
  const graph = rows
    .map((r, n) => {
      const cx = 24 + n * 50,
        color = r.close > r.open ? '#e85c6e' : '#406fd9'
      return `<g fill="${color}"><path d="M${cx} ${y(r.low)}V${y(r.high)}" stroke="${color}" stroke-width="2"/>
     <rect x="${cx - 9}" width="18" y="${y(Math.max(r.open, r.close))}" height="${Math.max(1, Math.abs(y(r.close) - y(r.open)))}" rx="1"/>
     <text x="${cx}" y="94" fill="#64728a" font-size="10" text-anchor="middle">${esc(r.date.slice(5))}</text></g>`
    })
    .join('')
  return `<div class="market">
 <div><strong>공통 자료 · 일봉</strong><p class="muted">가격 단위 원</p></div>
 <svg role="img" aria-label="가상 종목 일봉" viewBox="0 0 ${50 * rows.length} 100">${graph}</svg>
 ${materialTable(rows)}</div>`
}
function trialCard(i, side, review) {
  const isNew = side === 'after',
    type = i.raw.answerSpec?.type || 'CHOICE'
  const options = i.packet.options
  const optionList = options
    ? options
        .map((text, n) => {
          const target = i.raw.answerSpec?.targets?.[n]
          const cell = target && i.packet.rows?.find((r) => r.id === target.rowId)?.[target.field]
          return `<label><input type="radio" required name="choice" value="${n + 1}"><span>${esc(text)}</span>${cell != null ? `<strong>${esc(cell.toLocaleString('ko-KR'))}</strong>` : ''}</label>`
        })
        .join('')
    : `<label><input type="number" name="choice" step="any" required aria-label="숫자 답안">${esc(i.packet.unit)}</label>`
  return `<section class="panel version ${side}">
 <div class="row"><div class="inline"><h2>${isNew ? '수정본' : '기존 문항'}</h2>${tag({ SELECT: '자료 선택', CHOICE: '보기 선택', NUMBER: '숫자 입력' }[type], isNew ? 'Blue' : '')}<span class="muted mono">${esc(i.key)}</span></div>${review ? status(review.decision) : tag('평가 전')}</div>
 <p class="question-text">${esc(i.prompt)}</p>
 <form data-trial="${side}"><fieldset aria-label="${isNew ? '수정본' : '기존 문항'} 답안">${optionList}</fieldset>
 <div aria-live="polite" class="outcome"></div>
 <div class="row"><button class="btn" type="submit">답 확인</button><button class="textlink" type="reset">다시 풀기</button></div></form></section>`
}
function feedbackPair(pair) {
  const entries = [
    ['등록 정답', (i) => fmtAnswer(i, i.expected)],
    ['첫 오답 힌트', (i) => i.feedback?.incorrect],
    ['정답 해설', (i) => i.feedback?.correct || i.explanation],
    ['기회 소진 해설', (i) => i.feedback?.exhausted],
  ]
  return details(
    '정답 · 힌트 · 해설 비교',
    entries
      .filter(([, f]) => f(pair[0]))
      .map(
        ([title, f]) =>
          `<h4>${title}</h4><div class="duo answers">${pair.map((i) => `<p>${esc(f(i))}</p>`).join('')}</div>`,
      )
      .join(''),
  )
}
function editorForm(i, v) {
  const d = v.draft
  const field = (name, label, value) =>
    `<label>${label}<textarea name="${name}" rows="3" maxlength="2500" required>${esc(value)}</textarea></label>`
  return `<form id="draft-edit" class="edit-form">
 ${field('prompt', '지문', d.prompt)}
 ${d.options.length ? `<fieldset><legend>정답을 표시하고 보기 내용을 수정하세요.</legend>${d.options.map((text, n) => `<label class="edit-option"><input aria-label="정답 ${n + 1}번" name="answer" value="${n + 1}" type="radio" required ${d.answer === n + 1 ? 'checked' : ''}><textarea name="option" aria-label="보기 ${n + 1}" rows="2" maxlength="900" required>${esc(text)}</textarea></label>`).join('')}</fieldset>` : `<p>기존 자료와 채점 기준을 유지합니다. 등록 답　${esc(fmtAnswer(i, i.expected))}</p>`}
 ${i.feedback ? field('hint', '첫 오답 힌트', d.hint) : ''}
 ${field('explanation', '정답 해설', d.explanation)}
 ${i.feedback ? field('exhausted', '기회 소진 해설', d.exhausted || d.explanation) : ''}
 <div class="row"><span role="alert" class="bad"></span><div class="inline">${button('취소', 'type="button" data-cancel-edit')}<button class="btn primary" type="submit">수정하고 선택</button></div></div></form>`
}

function resultView(i, r) {
  const revised = r.after
  const pair = [i, revised]
  const rows = engines.map((m) =>
    tr([
      labels[m],
      ...pair.map((o) => mark(o.reviews[m])),
      `${sum(revised.reviews[m]) - sum(i.reviews[m])}점`,
    ]),
  )
  const sourceWarnings = i.issues
    .map((s) => '<p class="tip">원자료 검토 의견이 남아 있습니다. ' + esc(s) + '</p>')
    .join('')
  const heading = row(
    '<h2>재평가 결과</h2>',
    `<div class="inline">${status(i.decision)}${icon('arrow')}${status(revised.decision)}</div>`,
  )
  const scores = engines
    .map((m) =>
      details(
        labels[m] + ' · 기준별 점수와 판정 이유',
        table(
          ['기준', '기존 문항', '수정본'],
          db.method.rubric.map(([criterion], n) =>
            tr([
              esc(criterion),
              ...pair.map(
                (o) => `<b>${o.reviews[m].scores[n]}점</b>　${esc(o.reviews[m].reasons[n])}`,
              ),
            ]),
          ),
          'detailtable',
        ) +
          `<div class="duo answers">${pair.map((o) => `<div><h4>판단 근거와 반례</h4><p>${esc(o.reviews[m].risk)}</p><h4>제안</h4><p>${esc(o.reviews[m].change)}</p></div>`).join('')}</div>`,
      ),
    )
    .join('')
  function stat(m) {
    const people = Object.values(r.people).map((p) => p[m])
    const attempts = people.filter((p) => p.retry)
    const correct = total(people, (p) => p.learner.answer === revised.expected)
    return `<p>${labels[m]}　첫 정답 ${learnerSummary(i, m).first}/12 → ${correct}/12　${attempts.length ? `수정본 재시도 정답 ${total(attempts, (p) => p.retry.answer === revised.expected)}/${attempts.length}` : '재시도 없음'}</p>`
  }
  const learnerRows = db.method.personas
    .map(([pid, name]) =>
      details(
        `${pid} · ${name}`,
        engines
          .map((m) => {
            const old = db.people[pid][m],
              next = r.people[pid][m]
            const renderAttempt = (o, first, retry) =>
              [first, retry]
                .filter(Boolean)
                .map(
                  (a, n) =>
                    `<p><b class="${a.answer === o.expected ? 'result' : 'bad'}">${n ? '재시도' : '첫 답'}　${esc(fmtAnswer(o, a.answer))}</b><br>${esc(a.evidence)}</p>`,
                )
                .join('')
            return `<h4>${labels[m]}</h4><div class="duo answers"><div>기존${renderAttempt(i, old.learner[i.key], old.retry?.[i.key])}</div><div>수정본${renderAttempt(revised, next.learner, next.retry)}</div></div>`
          })
          .join(''),
      ),
    )
    .join('')
  return box(
    heading +
      sourceWarnings +
      `<p class="space">${esc(revised.flags.join(' · ') || '두 모델의 등급이 일치합니다.')}　기존 회차의 권고와 집계는 유지합니다.</p>` +
      table(['모델', '기존 문항', '수정본', '변화'], rows) +
      scores +
      details('수정본 독립 풀이와 보기별 근거', blindPanel(revised)) +
      `<div class="line">${engines.map(stat).join('')}<p class="muted">기존 문항은 여러 문제와 함께, 수정본은 한 문제씩 제시했습니다. 모의 풀이 결과만으로 학습 효과를 확정할 수 없습니다.</p></div>` +
      details('가상 학습자 12종의 응답 비교', learnerRows) +
      details(
        `수정본 실행 기록 ${r.traces.length}건`,
        pre({ commit: r.commit, lessonHash: r.lessonHash, created: r.created }) +
          r.traces
            .map((t) =>
              details(t.model.join(', ') + ' · ' + t.file.split('/').slice(-2).join('/'), pre(t)),
            )
            .join(''),
      ),
    'block',
  )
}
function editContent() {
  const i = item(editKey),
    v = activeVersion,
    r = db.comparisons[editMode]
  const agent = db.drafts[editKey]?.[v.engine]
  const modified = r?.after || asItem(i, v)
  const saved = selected()[editKey]
  const modes = Object.keys(db.drafts[editKey] || {}).map((m) => [m, labels[m] + ' 수정안'])
  if (!modes.length) modes.push(['manual', '원문에서 시작'])
  const history = revisionList(editKey)
  if (saved) modes.push(['saved', '선택본'])
  const tabs = modes
    .map(([mode, label]) =>
      button(
        label,
        `data-mode="${mode}" aria-pressed="${mode === editMode}"`,
        mode === editMode ? 'btn primary' : 'btn',
      ),
    )
    .join('')
  const historySelect = history.length
    ? `<select aria-label="재평가 기록" id="revision"><option value="" disabled ${db.comparisons[editMode] ? '' : 'selected'}>재평가 기록 ${history.length}건</option>${history.map(([id, c]) => `<option value="${esc(id)}" ${editMode === id ? 'selected' : ''}>${c.commit ? '수업 수정본 · ' + esc(c.after.key) : esc((labels[c.engine] || '직접 편집') + ' · ' + stamp(c.created) + ' · ' + c.after.raw.id.slice(-5))}</option>`).join('')}</select>`
    : ''
  const why = agent
    ? details(
        '에이전트 제안 원문과 반영 범위',
        `<p>${esc(i.reviews[v.engine].change)}</p><p><b>초안 반영</b>　${esc(agent.value.note)}</p><p class="muted">${esc(agent.file)}</p>`,
      )
    : ''
  return `<div class="row switcher"><div class="inline">${historySelect}${tabs}</div>
 <div class="inline">${button('직접 편집', 'data-edit', editMode === 'manual' ? 'btn primary' : 'btn')}${editMode === 'manual' ? '' : button(saved?.id && v.id === saved.id ? '선택 해제' : '이 수정안 선택', 'data-pick', saved?.id && v.id === saved.id ? 'btn' : 'btn primary')}</div></div>
 ${originLabel(v, r, agent)}${why}<div id="draft-form"></div>
 ${i.packet.prior?.length ? details('수업의 앞선 안내와 주문', i.packet.prior.map((s) => '<p>' + esc(s) + '</p>').join('')) : ''}
 ${materialView(i)}
 <div class="duo block">${trialCard(i, 'before', i)}${trialCard(modified, 'after', r?.after)}</div>
 ${box(feedbackPair([i, modified]), 'explanations block')}
 ${r ? resultView(i, r) : `<p class="tip block">수정안을 선택하고 재평가하면 두 모델의 점수와 근거, 가상 학습자별 응답을 비교할 수 있습니다.</p>`}`
}
function selectedBar() {
  const picked = Object.values(selected())
  const jobs = jobList.filter((j) => j.run === db.id)
  const busy = (key) => jobs.some((j) => j.before === key && !['done', 'failed'].includes(j.state))
  const active = jobs.filter((j) => !['done', 'failed'].includes(j.state))
  const statusText = (j) =>
    ({
      queued: '대기',
      running: `평가 중 ${j.done}/${j.total}`,
      publishing: '검증 중',
      failed: '실패',
      done: '완료',
    })[j.state]
  const rows = picked.map((v) =>
    tr([
      editLink(item(v.before), v.before),
      esc(labels[v.engine] + (v.edited ? ' · 편집' : '')),
      `<span class="crop">${esc(v.draft.prompt)}</span>`,
      button(
        '재평가',
        `data-evaluate="${esc(v.before)}" ${!evaluationToken || busy(v.before) ? 'disabled' : ''}`,
      ),
      button('해제', `data-remove="${esc(v.before)}"`, 'textlink'),
    ]),
  )
  const selectedList = picked.length
    ? details('선택 목록과 개별 재평가', table(['문항', '출처', '수정한 질문', '실행', ''], rows))
    : ''
  const state = jobs
    .slice()
    .reverse()
    .map(
      (j) =>
        `<div class="row space"><div class="inline">${tag(j.before)}<b>${statusText(j)}</b>${esc(j.error || '')}${selected()[j.before] && selected()[j.before].id !== j.id ? tag('이전 선택본') : ''}</div>${j.state === 'done' && db.comparisons[j.key] ? button('결과 비교', `data-result="${esc(j.key)}"`, 'textlink') : ''}</div>`,
    )
    .join('')
  return (
    `<div class="row switcher"><div class="inline"><b>선택한 수정본 ${picked.length}개</b>${active.length ? tag(active.length + '개 진행 중', 'Blue') : ''}<small>${esc(liveMessage)}</small></div>
 <div class="inline">${button('불러오기', 'data-import')}<input id="import-file" type="file" accept=".json,application/json" hidden>${button('선택본 JSON', `data-export ${!picked.length ? 'disabled' : ''}`)}
 ${button('선택 문항 재평가', `data-evaluate="all" ${!evaluationToken || !picked.length || picked.some((v) => busy(v.before)) ? 'disabled' : ''}`, 'btn primary')}</div></div>` +
    (!evaluationToken
      ? `<p class="muted">파일에서는 편집과 비교, JSON 저장이 가능합니다. 재평가는 저장소에서 <code>python3 scripts/tutor-curation/serve.py</code> 실행 후 ${'<a href="http://127.0.0.1:5185/#changes">로컬 대시보드</a>'}에서 진행하세요.</p>`
      : '') +
    selectedList +
    (jobs.length > 3 ? details('평가 진행 상황과 결과 ' + jobs.length + '건', state) : state)
  )
}
function comparisonPage() {
  const options = editOptions()
  if (!options.length) editFilter = ''
  if (!activeVersion || !editOptions().some((i) => i.key === editKey))
    selectEdit((!editFilter && db.comparisons['5-1-s2-v2']?.before) || editOptions()[0].key)
  return (
    title(
      '수정 전후 비교',
      '기존 문항과 수정본을 직접 풀어보고, 선택한 수정본만 다시 평가합니다.',
    ) +
    box(
      `<div id="picker">${editNavigation()}</div><div id="batch" aria-live="polite">${selectedBar()}</div>`,
      'chooser',
    ) +
    `<div id="comparison">${editContent()}</div>`
  )
}
function editNavigate(key, mode, scroll = true) {
  if (!editOptions().some((i) => i.key === key)) editFilter = ''
  selectEdit(key, mode)
  if (page !== 'changes' || scroll) render('changes')
  else {
    $('picker').innerHTML = editNavigation()
    $('batch').innerHTML = selectedBar()
    $('comparison').innerHTML = editContent()
  }
  if (!scroll) updateComparisonLink()
}
function saveVersion(v) {
  const id = newVersionId(v.before)
  selected()[v.before] = { ...v, id }
  liveMessage = persist()
  editNavigate(v.before, 'saved', false)
}
function removeVersion(key) {
  delete selected()[key]
  liveMessage = '선택을 해제했습니다.'
  persist()
  if (!editOptions().length) editFilter = ''
  editNavigate(
    editOptions().some((i) => i.key === editKey) ? editKey : editOptions()[0].key,
    undefined,
    false,
  )
}
function downloadSelection() {
  const data = Object.values(selected()).map((v) => ({
    ...v,
    after: revisedRaw(item(v.before), v),
  }))
  const a = document.createElement('a')
  a.href = URL.createObjectURL(
    new Blob([JSON.stringify({ run: db.id, commit: db.manifest.commit, items: data }, null, 2)], {
      type: 'application/json',
    }),
  )
  a.download = 'trade101-' + db.id + '-selected.json'
  a.click()
  setTimeout(() => URL.revokeObjectURL(a.href), 1500)
}

function showJobs() {
  const batch = $('batch')
  if (!batch) return
  const open = [...batch.querySelectorAll('details')].map((d) => d.open)
  batch.innerHTML = selectedBar()
  batch.querySelectorAll('details').forEach((d, n) => {
    d.open = !!open[n]
  })
}
async function refreshJobs() {
  if (!evaluationToken) return
  clearTimeout(jobTimer)
  try {
    const response = await fetch('/api/jobs')
    if (!response.ok) throw Error()
    const jobs = await response.json()
    for (const j of jobs) {
      const run = runs.find((r) => r.id === j.run)
      if (j.state === 'done' && run && !run.comparisons[j.key]) {
        const result = await fetch('/api/results/' + j.key)
        if (!result.ok) throw Error()
        run.comparisons[j.key] = await result.json()
        if (run === db && $('picker')) {
          $('picker').innerHTML = editNavigation()
          if (j.before === editKey && activeVersion?.id === j.id && !$('draft-edit')) {
            selectEdit(editKey, j.key)
            $('comparison').innerHTML = editContent()
            updateComparisonLink()
          }
        }
      }
    }
    jobList = jobs
    if (jobs.some((j) => !['done', 'failed'].includes(j.state)))
      jobTimer = setTimeout(refreshJobs, 3000)
  } catch {
    liveMessage = '진행 상태를 가져오지 못했습니다. 로컬 서버를 확인하세요.'
    jobTimer = setTimeout(refreshJobs, 10000)
  }
  showJobs()
}
function askForEvaluation(key) {
  const items = key === 'all' ? Object.values(selected()) : [selected()[key]]
  if (!evaluationToken || !items.length || !items.every(validSelection)) return
  const extra = total(items, (v) => item(v.before).kind === 'ANSWER') * 24
  popup(
    '선택한 수정본 재평가',
    [],
    box(
      `<h3>${items.length}개 문항 · 기본 평가 ${items.length * 28}건${extra ? ' · 오답 재시도 최대 ' + extra + '회' : ''}</h3>
 <p class="space">문항마다 기존 수업에 해당 수정본 하나만 적용합니다. Claude와 Codex가 수업 검토, 독립 풀이, 가상 학습자 12종의 풀이를 진행합니다.</p>
 <p class="tip space">수정 내용을 두 모델에 전송하며 계정 사용량이 발생합니다. 응답 검증에 실패하면 한 번 더 요청할 수 있습니다. 성공한 평가 기록은 로컬 저장소에 추가됩니다. 수업 원본과 팀 판정은 유지됩니다.</p>` +
        table(
          ['문항', '출처', '평가할 질문'],
          items.map((v) => tr([esc(v.before), esc(labels[v.engine]), esc(v.draft.prompt)])),
        ) +
        `<div role="alert" class="bad space"></div><div class="inline block">${button('취소', 'data-close')}${button('재평가 시작', 'id="start-evaluation"', 'btn primary')}</div>`,
    ),
  )
  const start = $('start-evaluation')
  start.onclick = async () => {
    start.disabled = true
    try {
      const response = await fetch('/api/evaluate', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-Evaluation': evaluationToken },
        body: JSON.stringify({ run: db.id, commit: db.manifest.commit, items }),
      })
      if (!response.ok)
        throw Error((await response.json()).error || '서버를 새로고침한 뒤 다시 시도하세요.')
      jobList = await response.json()
      $('detail').close()
      liveMessage = '평가를 요청했습니다. 완료 후 결과 비교를 누르세요.'
      showJobs()
      void refreshJobs()
    } catch (error) {
      $('detail').querySelector('[role=alert]').textContent = error.message
      start.disabled = false
    }
  }
}
function submitTrial(form) {
  const i = item(editKey),
    v = activeVersion
  const o = form.dataset.trial === 'before' ? i : db.comparisons[editMode]?.after || asItem(i, v)
  const right = Number(new FormData(form).get('choice')) === o.expected
  const final = right || !o.feedback || form.dataset.retry
  const text = right
    ? o.feedback?.correct || o.explanation
    : final
      ? o.feedback?.exhausted || o.explanation
      : o.feedback.incorrect
  form.querySelector('.outcome').innerHTML =
    `<b class="${right ? 'result' : 'bad'}">${right ? '정답입니다' : final ? '오답입니다' : '다시 시도해 보세요'}</b> ${esc(text)}`
  form.dataset.retry = '1'
  if (final) {
    form.querySelector('fieldset').disabled = true
    form.querySelector('[type=submit]').disabled = true
  }
}
function submitEdit(form) {
  const formData = new FormData(form),
    d = { ...activeVersion.draft }
  for (const k of ['prompt', 'hint', 'explanation', 'exhausted'])
    if (formData.has(k)) d[k] = formData.get(k).trim()
  d.options = formData.getAll('option').map((s) => s.trim())
  d.answer = d.options.length ? Number(formData.get('answer')) : null
  if (
    !d.prompt ||
    !d.explanation ||
    (formData.has('hint') && (!d.hint || !d.exhausted)) ||
    d.options.includes('') ||
    new Set(d.options).size !== d.options.length
  ) {
    form.querySelector('[role=alert]').textContent = '내용을 채우고 서로 다른 보기를 입력하세요.'
    return
  }
  saveVersion({ ...activeVersion, draft: d, edited: true })
}
function updateComparisonLink() {
  const suffix = db.comparisons[editMode] || engines.includes(editMode) ? '/' + editMode : ''
  history.replaceState(null, '', '#changes/' + editKey + suffix)
}
function loadComparison() {
  const match = location.hash.match(/^#changes(?:\/([^/]+\/[^/]+)(?:\/([\w-]+))?)?$/)
  if (!match) return render(page)
  const [, key, version] = match
  const valid =
    version &&
    (revisionList(key).some(([id]) => id === version) ||
      (engines.includes(version) && db.drafts[key]?.[version]))
  editNavigate(
    item(key)?.packet ? key : db.comparisons['5-1-s2-v2']?.before || independent()[0].key,
    valid ? version : undefined,
  )
}
document.addEventListener('submit', (e) => {
  const form = e.target
  if (form.dataset.trial || form.id === 'draft-edit') {
    e.preventDefault()
    if (form.dataset.trial) submitTrial(form)
    else submitEdit(form)
  }
})
document.addEventListener('reset', (e) => {
  const f = e.target
  if (!f.dataset.trial) return
  f.querySelector('.outcome').innerHTML = ''
  delete f.dataset.retry
  f.querySelector('fieldset').disabled = false
  f.querySelector('[type=submit]').disabled = false
})
document.addEventListener('change', (e) => {
  const { id, value } = e.target
  if (id === 'import-file' && e.target.files[0]) void importSelection(e.target.files[0])
  if (id === 'edit-filter') {
    editFilter = value
    editNavigate(editOptions()[0].key, undefined, false)
  }
  if (id === 'edit-item') editNavigate(value, undefined, false)
  if (id === 'revision' && value) editNavigate(editKey, value, false)
})
document.addEventListener('click', (e) => {
  const el = e.target.closest('button')
  if (!el) return
  const d = el.dataset
  if ('revise' in d) {
    editFilter = '수정'
    editNavigate(editOptions()[0].key)
  }
  if (d.compare) editNavigate(d.compare)
  if (d.result) editNavigate(db.comparisons[d.result].before, d.result)
  if (d.mode) editNavigate(editKey, d.mode, false)
  if (d.step) {
    const list = editOptions()
    const n = list.findIndex((i) => i.key === editKey)
    editNavigate(list[(n + Number(d.step) + list.length) % list.length].key, undefined, false)
  }
  if ('pick' in d) {
    if (activeVersion.id && selected()[editKey]?.id === activeVersion.id) removeVersion(editKey)
    else saveVersion(activeVersion)
  }
  if ('edit' in d) {
    $('draft-form').innerHTML = editorForm(item(editKey), activeVersion)
    $('draft-edit').querySelector('textarea').focus()
  }
  if ('cancelEdit' in d) $('draft-form').innerHTML = ''
  if ('export' in d) downloadSelection()
  if ('import' in d) $('import-file').click()
  if (d.remove) removeVersion(d.remove)
  if (d.evaluate) askForEvaluation(d.evaluate)
})

function stamp(at, seconds = 0) {
  const date = new Date(Date.parse(at) + seconds * 1000)
  return (
    date.toLocaleString('ko-KR', {
      timeZone: 'Asia/Seoul',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
    }) + ' KST'
  )
}
function originLabel(v, r, agent) {
  let source = '직접 편집'
  if (r?.commit) source = '교체 예시 · ' + r.commit.slice(0, 8) + ' · 커밋 ' + stamp(r.committedAt)
  else if (agent) {
    source =
      labels[v.engine] +
      ' 수정안 · ' +
      agent.model.join(', ') +
      ' · 생성 ' +
      stamp(agent.at, agent.seconds)
    if (v.edited || JSON.stringify(agent.value) !== JSON.stringify(v.draft))
      source += ' · 직접 편집함'
  } else if (v.engine === 'example') source = '수업 수정본에서 선택'
  if (r) {
    const end = Math.max(...r.traces.map((t) => Date.parse(t.at) + t.seconds * 1000))
    source += '　/　재평가 완료 ' + stamp(new Date(end).toISOString())
  }
  return '<p class="origin">' + esc(source) + '</p>'
}
function validSelection(v) {
  const i = item(v?.before),
    d = v?.draft
  if (!i?.packet || !d || !['manual', 'example', ...engines].includes(v.engine)) return false
  if (
    Object.keys(d).some(
      (k) =>
        !['prompt', 'explanation', 'note', 'hint', 'exhausted', 'options', 'answer'].includes(k),
    )
  )
    return false
  if (
    typeof v.id !== 'string' ||
    !v.id.startsWith(i.id + '-r') ||
    !/^[a-f0-9]{12}$/.test(v.id.slice(i.id.length + 2))
  )
    return false
  const nonempty = (s) => typeof s === 'string' && s.trim() && s.length <= 2500
  if (
    ![d.prompt, d.explanation, d.note].every(nonempty) ||
    (!nonempty(d.hint) && !(i.kind === 'QUIZ' && d.hint === ''))
  )
    return false
  if (d.exhausted !== undefined && (typeof d.exhausted !== 'string' || d.exhausted.length > 2500))
    return false
  if (!Array.isArray(d.options)) return false
  if (!d.options.length)
    return ['NUMBER', 'SELECT'].includes(i.raw.answerSpec?.type) && d.answer === null
  return (
    [4, i.raw.answerSpec?.choices?.length].includes(d.options.length) &&
    d.options.every((s) => nonempty(s) && s.length <= 900) &&
    new Set(d.options.map((s) => s.trim())).size === d.options.length &&
    Number.isInteger(d.answer) &&
    d.answer > 0 &&
    d.answer <= d.options.length
  )
}
async function importSelection(file) {
  const run = db
  try {
    if (file.size > 2000000) throw Error()
    const doc = JSON.parse(await file.text())
    if (
      run !== db ||
      doc.run !== db.id ||
      doc.commit !== db.manifest.commit ||
      !Array.isArray(doc.items) ||
      !doc.items.length ||
      !doc.items.every(validSelection) ||
      new Set(doc.items.map((v) => v.before)).size !== doc.items.length
    )
      throw Error()
    const conflicts = doc.items.filter((v) => selected()[v.before])
    if (
      conflicts.length &&
      !window.confirm(`기존 선택본 ${conflicts.length}개를 파일의 내용으로 바꿀까요?`)
    )
      return
    for (const { before, engine, draft, edited } of doc.items) {
      selected()[before] = { before, engine, draft, edited: !!edited, id: newVersionId(before) }
    }
    liveMessage = `${doc.items.length}개를 불러왔습니다. ` + persist()
    editFilter = 'saved'
    editNavigate(doc.items[0].before, 'saved', false)
  } catch {
    liveMessage = '같은 평가 회차에서 저장한 선택본 JSON을 확인하세요.'
    showJobs()
  }
}
function newVersionId(before) {
  return before.split('/')[1] + '-r' + crypto.randomUUID().replaceAll('-', '').slice(0, 12)
}

const materialNames = {
  price: '가격',
  previousClose: '전일 종가',
  changeRate: '등락률(%)',
  side: '구분',
  quantity: '수량',
  limitPrice: '지정가',
  orderType: '주문 방식',
  priority: '우선순위',
  time: '시각',
  ordered: '주문 수량',
  filled: '체결 수량',
  remaining: '미체결 수량',
  symbol: '종목',
  reservedQuantity: '예약 수량',
  availableQuantity: '주문 가능 수량',
  cash: '현금',
  reservedCash: '예약 금액',
  availableCash: '주문 가능 금액',
  grossProfit: '비용 전 손익',
  fee: '수수료',
  tax: '세금',
  netProfit: '비용 후 손익',
  date: '날짜',
  isBusinessDay: '영업일',
  withdrawableCash: '출금 가능 금액',
  label: '구분',
  amount: '금액',
  baseAmount: '기준 금액',
  weight: '비율(%)',
  open: '시가',
  high: '고가',
  low: '저가',
  close: '종가',
  volume: '거래량(주)',
  movingAverage: '이동평균',
  purchaseAmount: '매입금액',
  averagePrice: '평균단가',
  marketValue: '평가액',
  unrealizedPnl: '평가손익',
  returnRate: '수익률(%)',
  totalPurchaseAmount: '총 매입금액',
  totalMarketValue: '총 평가액',
  totalUnrealizedPnl: '총 평가손익',
  totalReturnRate: '총 수익률(%)',
  realizedPnl: '실현손익',
  totalAssets: '총자산',
}
function materialTable(rows) {
  const keys = [...new Set(rows.flatMap((r) => Object.keys(r)))].filter(
    (k) => !['id', 'period', 'tick', 'holdings', 'pendingOrders'].includes(k),
  )
  const format = (v) =>
    typeof v === 'number'
      ? v.toLocaleString('ko-KR')
      : esc(
          { true: '예', false: '아니요', SELL: '매도', BUY: '매수', LIMIT: '지정가' }[v] ??
            v ??
            '—',
        )
  return table(
    keys.map((k) => materialNames[k] || k),
    rows.map((r) => tr(keys.map((k) => format(r[k])))),
    'materials',
  )
}
function balanceView(balance) {
  const { holdings, pendingOrders, ...account } = balance
  const sections = Object.entries(account)
    .filter(([k]) => k !== 'tick')
    .map(
      ([k, v]) =>
        `<div>${esc(materialNames[k] || k)}　<b>${esc(v.toLocaleString('ko-KR'))}</b></div>`,
    )
  const group = (label, rows) => (rows.length ? `<h4>${label}</h4>` + materialTable(rows) : '')
  return details(
    '실습 진입 잔고 · 공통 자료',
    `<div class="balance">${sections.join('')}</div>` +
      group('보유 종목', holdings) +
      group('대기 주문', pendingOrders),
  )
}
