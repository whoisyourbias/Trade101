const availableDrafts = () => db.crossDrafts || db.drafts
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
      materialView: result.materialView,
      draft: result.draft || {
        ...asDraft(result.after.raw),
        note: '수업 변경 커밋 ' + result.commit.slice(0, 8) + '에서 가져온 예시입니다.',
      },
    }
  const proposal = availableDrafts()[i.key]?.[mode]
  if (proposal?.version) return proposed(i, proposal.version)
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
  if (d.rows) raw.material.data.rows = structuredClone(d.rows)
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
  const packet = { ...i.packet, prompt: d.prompt }
  if (d.rows && v.materialView) packet.screen = { ...packet.screen, material: v.materialView }
  if (d.options.length) {
    packet.options = d.options
    if (packet.screen)
      packet.screen = { ...packet.screen, material: { ...packet.screen.material, selection: [] } }
    delete packet.unit
  }
  return {
    ...i,
    key: v.id ? i.lesson + '/' + v.id : '초안',
    raw: revisedRaw(i, v),
    prompt: d.prompt,
    packet,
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
  const latest = saved && history.find(([, r]) => matchesVersion(saved, r))
  const pick = db.recommendations?.[key]?.choice
  editMode =
    mode ||
    (saved
      ? latest?.[0] || 'saved'
      : editFilter === 'evaluated'
        ? history.find(([, r]) => r.after.decision !== '평가 대기')?.[0]
        : history.find(([, r]) => r.commit)?.[0]) ||
    appliedVersions()[key] ||
    history.find(([, r]) => r.reviewScope === 'item')?.[0] ||
    pick ||
    Object.keys(availableDrafts()[key] || {})[0] ||
    'manual'
  if (engines.includes(editMode)) editMode = availableDrafts()[key]?.[editMode]?.version || editMode
  activeVersion = structuredClone(proposed(i, editMode))
}
function editLink(i, caption = '수정·비교') {
  return button(esc(caption) + ' ' + icon('next'), `data-compare="${esc(i.key)}"`, 'textlink')
}
function hasEvaluation(i) {
  const saved = selected()[i.key]
  if (saved) {
    const result = currentRecord(saved)
    return !!result && result.after.decision !== '평가 대기'
  }
  return revisionList(i.key).some(([, r]) => r.after.decision !== '평가 대기')
}
function editOptions() {
  return independent().filter(
    (i) =>
      !editFilter ||
      i.decision === editFilter ||
      (editFilter === 'saved' && selected()[i.key]) ||
      (editFilter === 'evaluated' && hasEvaluation(i)),
  )
}
function editNavigation() {
  const i = item(editKey),
    options = editOptions()
  const selectOptions = options
    .map((o) => {
      const saved = o.key === editKey ? activeVersion : selected()[o.key]
      const prefix = saved ? draftLabel(saved) : o.decision
      const text = saved?.draft.prompt || o.prompt
      return `<option value="${esc(o.key)}" ${i === o ? 'selected' : ''}>${esc(o.key)}　${esc(prefix)} · ${esc(text.slice(0, 55))}</option>`
    })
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
            ? independent().filter(hasEvaluation).length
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
function pricesView(i) {
  const screen = i.packet?.screen || i.screen
  if (!screen) return ''
  return `<div class="screen-prices">${screen.prices.map(([stock, price]) => `<span>${esc(stock)} <b>${esc(price)}</b></span>`).join('')}</div>`
}
function accountView(i) {
  const a = (i.packet?.screen || i.screen)?.account
  if (!a) return ''
  const stocks = a.holdings
  return `<section class="screen-account"><b>내 가상 계좌</b>
  <dl>${a.fields.map(([k, v]) => `<div><dt>${esc(k)}</dt><dd>${esc(v)}</dd></div>`).join('')}</dl>
  ${
    stocks.rows.length
      ? table(
          stocks.headers,
          stocks.rows.map((row) => tr(row.map(esc))),
          'materials',
        )
      : ''
  }
  ${a.notes.map((v) => `<p class="muted">${esc(v)}</p>`).join('')}
  ${a.pendingOrders.length ? '<b>대기 주문</b>' + a.pendingOrders.map((o) => `<p>${esc(o)}</p>`).join('') : ''}</section>`
}
function materialView(i, interactive = false) {
  const m = i.packet?.screen?.material
  if (!m) return ''
  const cell = (value, r, c) => {
    const sel = m.selection.find((s) => s.row === r && s.column === c)
    if (!sel) return esc(value)
    const label = i.packet.options[sel.option - 1]
    if (!interactive) return `<span class="cell-number">${sel.option}</span> ${esc(value)}`
    return `<label title="${esc(label)}"><input type="radio" name="choice" required value="${sel.option}" aria-label="${esc(label)} ${esc(value)}"><span>${esc(value)}</span></label>`
  }
  const body = m.card
    ? `<div class="screen-cards">${m.rows.map((row, r) => `<dl>${row.map((v, c) => `<div><dt>${esc(m.headers[c])}</dt><dd>${cell(v, r, c)}</dd></div>`).join('')}</dl>`).join('')}</div>`
    : table(
        m.headers,
        m.rows.map((row, r) => tr(row.map((v, c) => cell(v, r, c)))),
        'materials',
      )
  const instruction = interactive
    ? '자료에서 해당하는 칸을 눌러 고르세요.'
    : '칸의 번호는 풀이자에게 전달된 보기 번호입니다.'
  return `<section class="screen-material"><div class="inline">${tag(m.source, 'Blue')}<b>${esc(m.title)}</b></div>
    ${m.notice ? `<p class="muted">${esc(m.notice)}</p>` : ''}
    ${m.selection.length ? `<p class="guide">${instruction}</p>` : ''}${graphView(i)}${body}</section>`
}
function graphView(i) {
  const {
    kind,
    data: { rows },
  } = i.raw.material
  if (kind === 'ASSET_GRAPH')
    return `<div class="asset-bars">${rows.map((r) => `<div><span>${esc(r.time)} · ${esc(r.label)}</span><progress value="${Math.min(Math.max(Number(r.weight), 0), 100)}" max="100"></progress><strong>${esc(r.weight)}%</strong></div>`).join('')}</div>`
  if (kind !== 'CANDLE') return ''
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
  return `<svg class="candle-view" role="img" aria-label="캔들 차트" viewBox="0 0 ${50 * rows.length} 100">${graph}</svg>`
}
function trialCard(i, side, review, name) {
  const isNew = side === 'after',
    type = i.raw.answerSpec?.type || 'CHOICE'
  const options = i.packet.options
  const optionList =
    type === 'SELECT'
      ? ''
      : options
        ? options
            .map(
              (text, n) =>
                `<label><input type="radio" required name="choice" value="${n + 1}"><span>${esc(text)}</span></label>`,
            )
            .join('')
        : `<label><input type="number" name="choice" step="any" required aria-label="숫자 답안">${esc(i.packet.unit)}</label>`
  return `<section class="panel version ${side}">
 <div class="row"><div class="inline"><h2>${esc(name || '기존 문항')}</h2>${tag({ SELECT: '자료 선택', CHOICE: '보기 선택', NUMBER: '숫자 입력' }[type], isNew ? 'Blue' : '')}<span class="muted mono">${esc(i.key)}</span></div>${!isNew && review ? status(review.decision) : ''}</div>
 <div>${pricesView(i)}<p class="question-text">${esc(i.prompt)}</p>${isNew ? draftScope(activeVersion) : ''}</div>
 <form data-trial="${side}"><fieldset aria-label="${isNew ? '수정본' : '기존 문항'} 답안">${materialView(i, true)}${optionList}</fieldset>
 <div aria-live="polite" class="outcome"></div>
 <div class="row"><button class="btn" type="submit">답 확인</button><button class="textlink" type="reset">다시 풀기</button></div>${accountView(i)}</form></section>`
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
 ${materialEditor(i, v)}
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
      i.reviews[m] && revised.reviews[m]
        ? `${sum(revised.reviews[m]) - sum(i.reviews[m])}점`
        : '비교 불가',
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
              ...pair.map((o) =>
                o.reviews[m]
                  ? `<b>${o.reviews[m].scores[n]}점</b>　${esc(o.reviews[m].reasons[n])}`
                  : '미평가',
              ),
            ]),
          ),
          'detailtable',
        ) +
          `<div class="duo answers">${pair.map((o) => (!o.reviews[m] ? '<div>미평가</div>' : `<div><h4>판단 근거와 반례</h4><p>${esc(o.reviews[m].risk)}</p><h4>제안</h4><p>${esc(o.reviews[m].change)}</p></div>`)).join('')}</div>`,
      ),
    )
    .join('')
  function stat(m) {
    const people = Object.values(r.people)
      .map((p) => p[m])
      .filter(Boolean)
    const attempts = people.filter((p) => p.retry)
    const awaitingRetry =
      revised.feedback && people.some((p) => p.learner.answer !== revised.expected && !p.retry)
    const correct = total(people, (p) => p.learner.answer === revised.expected)
    if (!people.length) return '<p>' + labels[m] + '　수정본 학습자 응답 대기 (0/12)</p>'
    return `<p>${labels[m]}　첫 정답 ${learnerSummary(i, m).first}/${learnerSummary(i, m).n} → ${correct}/${people.length} (수신 ${people.length}/12)　${attempts.length ? `수정본 재시도 정답 ${total(attempts, (p) => p.retry.answer === revised.expected)}/${attempts.length}` : awaitingRetry ? '재시도 대기' : '재시도 없음'}</p>`
  }
  const learnerRows = db.method.personas
    .map(([pid, name]) =>
      details(
        `${pid} · ${name}`,
        engines
          .map((m) => {
            const old = db.people[pid][m],
              next = r.people[pid]?.[m]
            const renderAttempt = (o, first, retry) =>
              [first, retry]
                .filter(Boolean)
                .map(
                  (a, n) =>
                    `<p><b class="${a.answer === o.expected ? 'result' : 'bad'}">${n ? '재시도' : '첫 답'}　${esc(fmtAnswer(o, a.answer))}</b><br>${esc(a.evidence)}</p>`,
                )
                .join('')
            return `<h4>${labels[m]}</h4><div class="duo answers"><div>기존${renderAttempt(i, old?.learner?.[i.key], old?.retry?.[i.key]) || ' · 미실행'}</div><div>수정본${next ? renderAttempt(revised, next.learner, next.retry) : ' · 응답 대기'}</div></div>`
          })
          .join(''),
      ),
    )
    .join('')
  return box(
    heading +
      `<div class="target-summary"><div class="inline">${tag(labels[r.engine] || '수업 수정본', 'Blue')}<b>평가에 사용한 문항 · ${esc(revised.key)}</b></div><p class="space">${esc(revised.packet.prompt)}</p><p class="muted">${esc(revised.packet.options?.join('　·　') || '숫자 입력')}</p></div>` +
      sourceWarnings +
      `<p class="space">${esc(revised.flags.join(' · ') || '두 모델의 등급이 일치합니다.')}　기존 회차의 권고와 집계는 유지합니다.</p>` +
      table(['모델', '기존 문항', '수정본', '변화'], rows) +
      scores +
      details('수정본 독립 풀이와 보기별 근거', blindPanel(revised)) +
      `<div class="line">${engines.map(stat).join('')}<p class="muted">${r.cross ? '서로 다른 수업의 문항을 묶어 제시했습니다.' : '기존 문항은 여러 문제와 함께, 수정본은 한 문제씩 제시했습니다.'} 모의 풀이 결과만으로 학습 효과를 확정할 수 없습니다.</p></div>` +
      details('가상 학습자 12종의 응답 비교', learnerRows) +
      details(
        `수정본 실행 기록 ${r.traces.length}건`,
        pre({ commit: r.commit, lessonHash: r.lessonHash, created: r.created }) +
          r.traces
            .map((t) =>
              details(
                t.model.join(', ') + ' · ' + t.file.split('/').slice(-2).join('/'),
                pre({ ...t, input: t.input || db.inputs[t.hash] }),
              ),
            )
            .join(''),
      ),
    'block',
  )
}
function matchesVersion(v, r) {
  return (
    r.before === v.before &&
    r.after.raw.id === v.id &&
    JSON.stringify(r.after.raw) === JSON.stringify(revisedRaw(item(v.before), v))
  )
}
function currentRecord(v) {
  if (!v?.id) return
  return revisionList(v.before).find(([, r]) => matchesVersion(v, r))?.[1]
}
function editorResult() {
  const record = db.comparisons[editMode]
  return record?.before === editKey && record.after.raw.id === activeVersion.id ? record : undefined
}
function currentJob(key) {
  return jobList.find(
    (j) => j.run === db.id && j.before === key && !['done', 'failed'].includes(j.state),
  )
}
function evaluationBar() {
  const v = activeVersion,
    job = currentJob(editKey),
    result = editorResult()
  const running = job?.id === v.id && !!job
  const state = running
    ? tag(
        job.state === 'queued'
          ? '평가 대기'
          : job.state === 'publishing'
            ? '결과 검증 중'
            : `평가 중 ${job.done}/${job.total}`,
        'Blue',
      )
    : result
      ? `<div class="inline">${status(result.after.decision)}<b>${engines.map((m) => labels[m] + ' ' + (result.after.reviews[m] ? sum(result.after.reviews[m]) + '점' : '대기')).join(' · ')}</b>${learnerProgress(result.after)}</div>`
      : tag('재평가 기록 없음')
  const failed = jobList.findLast(
    (j) => j.run === db.id && j.before === editKey && j.id === v.id && j.state === 'failed',
  )
  const agent = labels[v.engine] || '수정본'
  const title =
    editMode === 'manual'
      ? '먼저 편집하세요'
      : running
        ? '평가 중'
        : job
          ? '다른 버전 평가 중'
          : `${agent}${engines.includes(v.engine) ? ' 수정안' : ''} 재평가`
  const disabled = !evaluationToken || job || sending || editMode === 'manual'
  return `<div class="row"><div class="inline">${state}</div>
 <div class="inline">${result ? button('결과 보기', 'data-show-result', 'textlink') : ''}
 ${button(title, `id="evaluate-current" ${disabled ? 'disabled' : ''}`, 'btn primary')}</div></div>
 ${failed ? `<p class="bad">${esc(failed.error)}</p>` : ''}
 ${db.partial ? `<small>전체 평가가 완료된 후 수정본을 재평가할 수 있습니다.</small>` : evaluationToken ? `<small>재평가를 누르면 이 버전만 Claude와 Codex에 전송합니다. 기본 28회 호출${item(editKey).kind === 'ANSWER' ? ' · 실습 오답 재시도 별도' : ''}</small>` : `<small>새 평가는 <a href="http://127.0.0.1:5185/${esc(location.hash)}">로컬 서버</a>에서 실행할 수 있습니다.</small>`}`
}
function editContent() {
  const i = item(editKey),
    v = activeVersion,
    r = editorResult()
  const agent = availableDrafts()[editKey]?.[v.engine]
  const modified = r?.after || asItem(i, v)
  const saved = selected()[editKey],
    history = revisionList(editKey)
  const tabs = db.recommendations?.[editKey]
    ? ''
    : engines
        .map((m) => {
          if (!availableDrafts()[editKey]?.[m]) {
            const review = i.reviews[m]
            const state = !review
              ? db.partial
                ? '수업 검토 대기'
                : '미평가'
              : sum(review) >= 17
                ? `${sum(review)}점 · 유지 권고`
                : db.partial
                  ? '수정안 생성 대기'
                  : '수정안 미생성'
            return `<span class="muted" data-draft-status="${m}">${labels[m]} · ${state}</span>`
          }
          const active = v.engine === m && !v.edited && (!r || r.cross)
          return button(
            labels[m] + ' 수정안',
            `data-mode="${m}" aria-pressed="${active}"`,
            active ? 'btn primary' : 'btn',
          )
        })
        .join('')
  const back = saved && v.id !== saved.id ? button('내 선택본', 'data-mode="saved"', 'btn') : ''
  const previous = history.length
    ? `<select id="revision" aria-label="이전 기록"><option value="" disabled selected>이전 기록 ${history.length}건</option>${history.map(([id, c]) => `<option value="${esc(id)}">${esc(labels[c.engine] || '수업 수정본')} · ${esc(stamp(c.created || c.committedAt))} · ${esc(c.after.decision)} · ${esc(c.after.raw.id.slice(-5))}</option>`).join('')}</select>`
    : ''
  const why = agent
    ? details(
        '제안 원문과 반영 범위',
        `<p>${esc(i.reviews[v.engine].change)}</p><p>${esc(agent.value.note)}</p><p class="muted">${esc(agent.file)}</p>`,
      )
    : ''
  const meta = originLabel(v, r, agent)
  const name = r
    ? `${labels[v.engine]} · ${r.after.decision === '평가 대기' ? '일부 검증 대기' : '재평가한 버전'}`
    : editMode === 'manual'
      ? '원문에서 시작'
      : `${draftLabel(v)}${engines.includes(v.engine) ? ' 수정안' : ''}`
  const paired = !!r?.cross
  return `${recommendBar(i, r)}<div class="row switcher"><div class="inline">${tabs}${back}${button('직접 편집', 'data-edit')}</div>
 <div class="inline">${previous}${button(paired ? '원문 닫기' : '원문과 비교', 'data-toggle-original aria-pressed="' + paired + '"')}</div></div>
 <div id="draft-form"></div>
 <div id="evaluation-bar" class="panel" aria-live="polite">${evaluationBar()}</div>
 <div id="eval-error" class="bad" role="alert"></div>
 <div id="versions" class="block ${paired ? 'duo' : ''}">${paired ? trialCard(i, 'before', i) : ''}${trialCard(modified, 'after', r?.after, name)}</div>
 <div id="original-help">${paired ? box(feedbackPair([i, modified]), 'explanations block') : ''}</div>
 ${i.packet.prior?.length ? details('앞선 단계 지문', i.packet.prior.map((s) => '<p>' + esc(s) + '</p>').join('')) : ''}
 ${meta}${why}
 ${r ? `<div id="assessment">${resultView(i, r)}</div>` : ''}`
}
function toggleOriginal(buttonEl) {
  const opening = !$('versions').querySelector('.before')
  buttonEl.setAttribute('aria-pressed', String(opening))
  buttonEl.textContent = opening ? '원문 닫기' : '원문과 비교'
  const i = item(editKey)
  $('versions').classList.toggle('duo', opening)
  if (opening) {
    $('versions').insertAdjacentHTML('afterbegin', trialCard(i, 'before', i))
    $('original-help').innerHTML = box(
      feedbackPair([i, editorResult()?.after || asItem(i, activeVersion)]),
      'explanations block',
    )
  } else {
    $('versions').querySelector('.before').remove()
    $('original-help').replaceChildren()
  }
}
function selectedBar() {
  const picked = Object.values(selected())
  const rows = picked.map((v) =>
    tr([
      editLink(item(v.before), v.before),
      esc(draftLabel(v)),
      esc(v.draft.prompt),
      currentJob(v.before)?.id === v.id
        ? tag('평가 중')
        : currentRecord(v)
          ? status(currentRecord(v).after.decision)
          : tag('재평가 기록 없음'),
      button('빼기', `data-remove="${esc(v.before)}"`, 'textlink'),
    ]),
  )
  return `<details><summary>여러 문항 평가 · 선택 ${picked.length}개</summary>
 <div class="inline">${button('선택본 불러오기', 'data-import')}<input id="import-file" type="file" accept=".json,application/json" hidden>
 ${button('선택본 JSON', `data-export ${!picked.length ? 'disabled' : ''}`)}
 ${button('선택 문항 재평가', `data-evaluate="all" ${!evaluationToken || !picked.length || sending || picked.some((v) => currentJob(v.before)) ? 'disabled' : ''}`, 'btn primary')}</div>
 <p class="muted">${esc(liveMessage)}</p>
 ${rows.length ? table(['문항', '수정안', '선택한 지문', '상태', ''], rows) : '<p>Claude 또는 Codex 수정안을 누르면 목록에 추가됩니다.</p>'}
 </details>`
}
function comparisonPage() {
  const options = editOptions()
  if (!options.length) editFilter = ''
  if (!activeVersion || !editOptions().some((i) => i.key === editKey))
    selectEdit(editOptions()[0].key)
  return (
    title(
      '수정 전후 비교',
      '수정안을 누르면 대시보드 문항이 바로 바뀝니다. 실제 수업은 그대로 유지됩니다.',
    ) +
    box(`<div id="picker">${editNavigation()}</div>`, 'chooser') +
    `<div id="comparison">${editContent()}</div><div id="batch" class="panel">${selectedBar()}</div>`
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
  const record = !v.edited && currentRecord(v)
  const id = record ? v.id : newVersionId(v.before)
  const previous = selected()[v.before]
  if (
    previous?.approved &&
    previous.id !== id &&
    !confirm('선택을 바꾸면 이 문항의 기존 승인이 해제됩니다. 계속할까요?')
  )
    return
  selected()[v.before] = { ...v, id, approved: previous?.id === id ? previous.approved : undefined }
  liveMessage = draftLabel(v) + ' 수정본을 선택했습니다. ' + persist()
  editNavigate(v.before, record?.evaluationId || 'saved', false)
}
function removeVersion(key) {
  if (selected()[key]?.approved && !confirm('승인한 문항을 목록에서 뺄까요?')) return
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
  if ($('evaluation-bar')) $('evaluation-bar').innerHTML = evaluationBar()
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
    if ($('matching')) filterRows()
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
  if (
    items.some((v) => selected()[v.before]?.approved) &&
    !confirm('새 평가를 시작하면 선택한 문항의 기존 승인이 해제됩니다. 계속할까요?')
  )
    return
  if (!evaluationToken || !items.length || !items.every(validSelection)) return
  const targets = items.map(evaluationTarget)
  const extra = total(items, (v) => item(v.before).kind === 'ANSWER') * 24
  popup(
    '선택한 수정본 재평가',
    [],
    box(
      `<h3>${items.length}개 문항 · 기본 평가 ${items.length * 28}건${extra ? ' · 오답 재시도 최대 ' + extra + '회' : ''}</h3>
 <p class="space">기존 수업에 수정본을 하나씩 넣어 선택한 문항만 채점합니다. Claude와 Codex가 앞뒤 흐름을 검토하고 독립 풀이와 가상 학습자 12종의 풀이를 진행합니다.</p>
 <p class="tip space">수정 내용을 두 모델에 전송하며 계정 사용량이 발생합니다. 응답 검증에 실패하면 한 번 더 요청할 수 있습니다. 성공한 평가 기록은 로컬 저장소에 추가됩니다. 수업 원본과 팀 판정은 유지됩니다.</p>` +
        targets.map(submissionSummary).join('') +
        `<div role="alert" class="bad space"></div><div class="inline block">${button('취소', 'data-close')}${button('재평가 시작', 'id="start-evaluation"', 'btn primary')}</div>`,
    ),
  )
  $('start-evaluation').onclick = () => sendEvaluations(items, true, targets)
}
let sending = false
function evaluationTarget(v) {
  const id = v.id && !currentRecord(v) ? v.id : newVersionId(v.before)
  const version = { ...v, id }
  return { ...version, after: revisedRaw(item(v.before), version) }
}
async function sendEvaluations(items, batch = false, targets = items.map(evaluationTarget)) {
  if (!evaluationToken || !items.length || sending || items.some((v) => currentJob(v.before)))
    return
  const run = db
  if (!targets.every(validSelection)) return
  const errorEl = batch ? $('detail').querySelector('[role=alert]') : $('eval-error')
  const previous = activeVersion
  sending = true
  if (batch) $('start-evaluation').disabled = true
  showJobs()
  try {
    const response = await fetch('/api/evaluate', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-Evaluation': evaluationToken },
      body: JSON.stringify({ run: run.id, commit: run.manifest.commit, items: targets }),
    })
    if (!response.ok) throw Error((await response.json()).error || '새로고침한 뒤 다시 시도하세요.')
    jobList = await response.json()
    if (batch && $('detail').open) $('detail').close()
    if (db === run) {
      for (const [n, target] of targets.entries()) {
        const v = { ...items[n], id: target.id, approved: undefined }
        if ((!batch && previous === activeVersion) || selected()[v.before]?.id === items[n].id) {
          selected()[v.before] = v
        }
      }
      liveMessage = persist()
      if (
        $('comparison') &&
        activeVersion === previous &&
        targets.some((t) => t.before === editKey && t.id === selected()[editKey]?.id) &&
        !$('draft-edit')
      ) {
        editNavigate(editKey, 'saved', false)
      }
    }
    void refreshJobs()
  } catch (error) {
    if (errorEl) errorEl.textContent = error.message
    if (batch && $('start-evaluation')) $('start-evaluation').disabled = false
  } finally {
    sending = false
    showJobs()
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
async function submitEdit(form) {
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
  const original = activeVersion
  const version = { ...original, draft: d, edited: true, id: newVersionId(editKey) }
  const submit = form.querySelector('[type=submit]')
  submit.disabled = true
  try {
    await updateMaterial(form, version)
    if (activeVersion === original && form.isConnected) saveVersion(version)
  } catch (e) {
    form.querySelector('[role=alert]').textContent = e.message
  } finally {
    submit.disabled = false
  }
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
      (engines.includes(version) && availableDrafts()[key]?.[version]))
  editNavigate(item(key)?.packet ? key : independent()[0].key, valid ? version : undefined)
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
  const el = e.target.closest('button,tr[data-compare]')
  if (!el) return
  const d = el.dataset
  if ('revise' in d) {
    editFilter = '수정'
    editNavigate(editOptions()[0].key)
  }
  if (d.compare) editNavigate(d.compare)
  if (d.result) editNavigate(db.comparisons[d.result].before, d.result)
  if (engines.includes(d.mode)) saveVersion(proposed(item(editKey), d.mode))
  else if (d.mode === 'saved') editNavigate(editKey, undefined, false)
  if ('toggleOriginal' in d) toggleOriginal(el)
  if ('showResult' in d) $('assessment')?.scrollIntoView({ block: 'start' })
  if (el.id === 'evaluate-current') void sendEvaluations([activeVersion])
  if (d.step) {
    const list = editOptions()
    const n = list.findIndex((i) => i.key === editKey)
    editNavigate(list[(n + Number(d.step) + list.length) % list.length].key, undefined, false)
  }
  if ('edit' in d) {
    $('draft-form').innerHTML = editorForm(item(editKey), activeVersion)
    $('evaluation-bar').hidden = true
    $('draft-edit').querySelector('textarea').focus()
  }
  if ('cancelEdit' in d) {
    $('draft-form').innerHTML = ''
    $('evaluation-bar').hidden = false
  }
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
    source +=
      (r.after.decision === '평가 대기' || r.after.learnerPending?.length
        ? '　/　최근 응답 '
        : '　/　재평가 완료 ') + stamp(new Date(end).toISOString())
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
        ![
          'prompt',
          'explanation',
          'note',
          'hint',
          'exhausted',
          'options',
          'answer',
          'rows',
        ].includes(k),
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
  if (
    d.rows != null &&
    (!Array.isArray(d.rows) ||
      i.raw.material?.source !== 'EXAMPLE' ||
      !d.options.length ||
      !Array.isArray(v.materialView?.rows) ||
      !Array.isArray(v.materialView.headers) ||
      !Array.isArray(v.materialView.selection))
  )
    return false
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
    const imports = doc.items.map((v) => ({
      before: v.before,
      engine: v.engine,
      draft: v.draft,
      edited: !!v.edited,
      id: newVersionId(v.before),
    }))
    const changed = imports.filter((v) => v.draft.rows)
    if (changed.length) {
      const views = await previewMaterials(changed)
      for (const v of changed) v.materialView = views[v.before]
    }
    if (db !== run) return
    for (const v of imports) {
      selected()[v.before] = v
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

function draftLabel(v) {
  return labels[v.engine] + (v.edited && v.engine !== 'manual' ? ' · 편집' : '')
}
function draftScope(v) {
  if (v.draft.options.length) return ''
  const kind = item(v.before).raw.answerSpec.type === 'SELECT' ? '자료 선택' : '숫자 입력'
  return `<p class="tip space"><b>${kind} 방식과 등록 정답 유지</b>　${esc(v.draft.note)}</p>`
}
function submissionSummary(v) {
  const i = item(v.before)
  const next = asItem(i, v)
  const repeat = revisionList(v.before).find(([, r]) => {
    const raw = r.after.raw
    return JSON.stringify({ ...raw, id: v.id }) === JSON.stringify(next.raw)
  })
  const choices =
    next.packet.options?.map((s, n) => `${n + 1}. ${esc(s)}`).join('　') || '숫자 입력'
  return `<div class="target-summary">
   <div class="inline">${tag(draftLabel(v), 'Blue')}<b>${esc(v.before)} → ${esc(next.key)}</b></div>
   <p class="space">${esc(next.packet.prompt)}</p>
   <p class="muted">${choices}</p>
   <p><b>채점 기준</b>　${esc(fmtAnswer(next, next.expected))}</p>
   ${draftScope(v)}
   ${repeat ? `<div class="inline space">${tag('동일한 문항을 이미 평가했습니다', 'Amber')}${button('기존 결과 비교', `data-result="${esc(repeat[0])}"`, 'textlink')}</div>` : ''}
   ${details('원문과 피드백 대조', `<p><b>기존 문항</b>　${esc(i.prompt)}</p>` + feedbackPair([i, next]))}
  </div>`
}
