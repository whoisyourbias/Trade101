const amountFields = {
  price: '가격',
  previousClose: '전일 종가',
  changeRate: '등락률',
  quantity: '수량',
  ordered: '주문 수량',
  filled: '체결 수량',
  remaining: '남은 수량',
  limitPrice: '지정가',
  reservedQuantity: '예약 수량',
  availableQuantity: '가능 수량',
  cash: '현금',
  reservedCash: '예약 현금',
  availableCash: '주문 가능 금액',
  grossProfit: '비용 전 손익',
  fee: '수수료',
  tax: '세금',
  netProfit: '순손익',
  withdrawableCash: '출금 가능 금액',
  amount: '금액',
  baseAmount: '기준 금액',
  weight: '비중',
  open: '시가',
  close: '종가',
  high: '고가',
  low: '저가',
  volume: '거래량',
  movingAverage: '이동평균',
  date: '날짜',
  time: '시각',
  isBusinessDay: '영업일',
  label: '이름',
}

function materialEditor(i, v) {
  const m = i.raw.material
  if (m?.source !== 'EXAMPLE' || !v.draft.options.length) return ''
  if (!evaluationToken)
    return '<p class="tip">예시 데이터 편집은 로컬 서버에서 사용할 수 있습니다.</p>'
  const rows = v.draft.rows || m.data.rows
  const fields = rows
    .map(
      (r, n) =>
        '<fieldset><legend>' +
        (n + 1) +
        '행　' +
        esc(r.side || r.symbol || r.period || '') +
        '</legend><div class="data-fields">' +
        Object.entries(r)
          .filter(([k]) => amountFields[k])
          .map(([k, val]) => {
            const attrs = 'data-row="' + n + '" data-field="' + k + '" required'
            const input =
              typeof val === 'boolean'
                ? '<select ' +
                  attrs +
                  '><option value="yes" ' +
                  (val ? 'selected' : '') +
                  '>영업일</option><option value="no" ' +
                  (!val ? 'selected' : '') +
                  '>휴장</option></select>'
                : '<input ' +
                  attrs +
                  ' type="' +
                  (typeof val === 'number' ? 'number' : k === 'label' ? 'text' : k) +
                  '" step="any" value="' +
                  esc(val) +
                  '">'
            return '<label>' + esc(amountFields[k]) + input + '</label>'
          })
          .join('') +
        '</div></fieldset>',
    )
    .join('')
  return details(
    '예시 표 편집 · ' + rows.length + '행',
    '<p>표와 지문, 보기, 정답을 함께 확인하세요. 저장할 때 Vue에서 표를 다시 만듭니다.</p>' +
      fields,
  )
}

async function postCuration(path, data) {
  if (!evaluationToken) throw Error('로컬 서버에서 다시 시도하세요.')
  const response = await fetch('/api/' + path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Evaluation': evaluationToken },
    body: JSON.stringify(data),
  })
  const result = await response.json()
  if (!response.ok) throw Error(result.error || '처리할 수 없습니다.')
  return result
}
function previewMaterials(list) {
  return postCuration('preview', {
    run: db.id,
    commit: db.manifest.commit,
    items: list.map((v) => ({ ...v, after: revisedRaw(item(v.before), v) })),
  })
}
async function updateMaterial(form, v) {
  const fields = form.querySelectorAll('[data-row][data-field]')
  if (!fields.length) return
  const original = item(v.before).raw.material.data.rows
  const rows = structuredClone(v.draft.rows || original)
  for (const el of fields) {
    const row = rows[Number(el.dataset.row)],
      k = el.dataset.field
    row[k] =
      typeof row[k] === 'number'
        ? Number(el.value)
        : typeof row[k] === 'boolean'
          ? el.value === 'yes'
          : el.value.trim()
  }
  v.draft.rows = JSON.stringify(rows) === JSON.stringify(original) ? null : rows
  if (v.draft.rows) v.materialView = (await previewMaterials([v]))[v.before]
  else delete v.materialView
}

const points = (i) => engines.map((m) => (i.reviews[m] ? sum(i.reviews[m]) : '대기')).join(' / ')
const appliedByRun = JSON.parse($('applied').textContent)
const appliedVersions = () => appliedByRun[db.id] || {}
function averageScore(after) {
  if (engines.some((engine) => !after.reviews[engine])) return null
  return engines.reduce((total, engine) => total + sum(after.reviews[engine]), 0) / engines.length
}
function averageLabel(after) {
  const score = averageScore(after)
  return score === null ? '' : '<small>평균 ' + score + '점</small>'
}
function averageTie(rec) {
  if (rec.label === '평가 대기' || engines.some((engine) => !rec.versions[engine])) return false
  const [first, second] = engines.map((engine) =>
    averageScore(db.comparisons[rec.versions[engine]].after),
  )
  return first !== null && first === second
}
const shortlistRoute =
  /^#recommend(?:\/(decided|pass|tie|average-tie|applied|rewrite|reassessed|pending|approved|[123]))?$/
let shortlist = 'all',
  approvalMessage = '',
  applying = false
function canApprove(r) {
  return (
    !!r?.evaluationId &&
    r.after.decision === '유지' &&
    !r.after.flags.length &&
    (!r.cross || db.recommendations[r.before].label !== '평가 대기')
  )
}
function approvedRecord(v) {
  if (!v?.approved) return
  const r = currentRecord(v)
  if (canApprove(r) && v.approved === r.evaluationId) return r
}
const approvals = () => Object.values(selected()).filter(approvedRecord)
function approveButton(r) {
  if (!canApprove(r)) return ''
  const approved = selected()[r.before]?.approved === r.evaluationId
  return button(
    approved ? '승인 취소' : '이 버전 승인',
    'data-approve="' + esc(r.evaluationId) + '" ' + (applying ? 'disabled' : ''),
    approved ? 'btn' : 'btn primary',
  )
}
function learnerProgress(after) {
  const missing = after.learnerPending
  if (!missing) return ''
  return '<small>가상 학습자 · ' + (missing.length ? esc(missing.join(' · ')) : '완료') + '</small>'
}
function recommendBar(i, r) {
  const rec = db.recommendations?.[i.key]
  if (!rec) return r ? '<div class="inline">' + approveButton(r) + '</div>' : ''
  const winner = rec.choice
  const cards = engines
    .map((m) => {
      const entry = db.comparisons[rec.versions[m]]
      if (!entry) return '<span class="muted">' + labels[m] + ' · 원문 유지 권고</span>'
      const active = r === entry
      return (
        '<button class="score-card ' +
        (active ? 'chosen' : '') +
        '" data-mode="' +
        m +
        '" aria-pressed="' +
        active +
        '"><span>' +
        esc(labels[m] + ' 수정안') +
        ' ' +
        (m === winner ? tag('추천', 'Green') : '') +
        (appliedVersions()[i.key] === rec.versions[m] ? tag('수업 반영', 'Green') : '') +
        '</span><b>' +
        points(entry.after) +
        '</b>' +
        averageLabel(entry.after) +
        '<small>' +
        esc(rec.reasons[m]) +
        '</small>' +
        learnerProgress(entry.after) +
        '</button>'
      )
    })
    .join('')
  return (
    '<section class="panel short-review">' +
    row(
      '<h3>' +
        rec.priority +
        '순위　' +
        (winner ? esc(rec.label) + ' 수정안 추천' : esc(rec.label)) +
        '</h3>',
      '<div class="inline">' + approveButton(r) + goto('recommend', '추천·승인 목록') + '</div>',
    ) +
    '<div class="score-grid"><div class="score-card"><span>원본</span><b>' +
    points(i) +
    '</b><small>Claude / Codex 점수</small></div>' +
    cards +
    '</div>' +
    (r?.materialView
      ? '<p class="muted">수정한 예시 표가 적용됐습니다. 상단 시세와 계좌는 진입 시점과 같습니다.</p>'
      : '') +
    '</section>'
  )
}
function approvalsPayload() {
  return {
    run: db.id,
    commit: db.manifest.commit,
    approved: approvals().map((v) => {
      const r = currentRecord(v)
      return {
        before: v.before,
        version: r.evaluationId,
        lessonHash: r.lessonHash,
        after: r.after.raw,
        confirmed: true,
      }
    }),
  }
}
function latestReassessments() {
  const results = new Map()
  for (const entry of Object.values(db.comparisons)) {
    if (entry.reviewScope !== 'item' || !db.recommendations[entry.before]) continue
    const prior = results.get(entry.before)
    if (!prior || entry.created > prior.created) results.set(entry.before, entry)
  }
  return results
}
function reassessmentCell(result) {
  if (!result) return '—'
  return (
    button(points(result.after), 'data-result="' + esc(result.evaluationId) + '"', 'textlink') +
    averageLabel(result.after) +
    status(result.after.decision) +
    (appliedVersions()[result.before] === result.evaluationId ? tag('수업 반영', 'Green') : '')
  )
}
function reviewRows(reassessed) {
  const list = Object.entries(db.recommendations).sort((a, b) => a[1].priority - b[1].priority)
  const rows = list.filter(
    ([key, r]) =>
      shortlist === 'all' ||
      shortlist === String(r.priority) ||
      (shortlist === 'pass' && r.choice) ||
      (shortlist === 'decided' && r.label !== '평가 대기') ||
      (shortlist === 'tie' && r.label === '동점 검토') ||
      (shortlist === 'average-tie' && averageTie(r)) ||
      (shortlist === 'applied' && appliedVersions()[key]) ||
      (shortlist === 'rewrite' && r.label === '재작성') ||
      (shortlist === 'reassessed' && reassessed.has(key)) ||
      (shortlist === 'pending' && r.label === '평가 대기') ||
      (shortlist === 'approved' && approvedRecord(selected()[key])),
  )
  return table(
    [
      '순위·문항',
      '원본',
      'Claude 수정안',
      'Codex 수정안',
      '기존 추천',
      ...(reassessed.size ? ['재평가'] : []),
      '승인',
    ],
    rows.map(([key, rec]) => {
      const i = item(key),
        v = selected()[key]
      const picked = approvedRecord(v)
      const winner = db.crossSummary.selected[key]
      const cols = engines.map((m) => {
        const id = rec.versions[m]
        if (!id) return '<span class="muted">—</span>'
        const result = db.comparisons[id]
        return (
          button(points(result.after), 'data-result="' + id + '"', 'textlink') +
          averageLabel(result.after) +
          (appliedVersions()[key] === id ? tag('수업 반영', 'Green') : '') +
          '<small>' +
          esc(rec.reasons[m]) +
          '</small>' +
          learnerProgress(result.after)
        )
      })
      return tr([
        '<span class="muted">' +
          rec.priority +
          '순위</span>　' +
          editLink(i, key) +
          '<small>' +
          esc(lesson(i.lesson).title) +
          '</small>',
        points(i),
        ...cols,
        tag(rec.label, rec.choice ? 'Green' : 'Amber'),
        ...(reassessed.size ? [reassessmentCell(reassessed.get(key))] : []),
        picked
          ? button(
              esc(draftLabel(v)) + ' 승인됨',
              'data-result="' + esc(picked.evaluationId) + '"',
              'textlink',
            )
          : winner
            ? button('추천안 비교', 'data-result="' + esc(winner) + '"')
            : button('비교하기', 'data-compare="' + esc(key) + '"'),
      ])
    }),
    'shortlist',
  )
}
function recommendationsPage() {
  if (!db.recommendations) return title('추천·승인', '교차 평가 기록이 없습니다.')
  const list = Object.values(db.recommendations)
  const { decidedQuestions, decisions, selected: winners } = db.crossSummary
  const passed = Object.values(winners)
  const waiting = passed.filter((id) => db.comparisons[id].after.learnerPending.length).length
  const n = approvals().length
  const reassessed = latestReassessments()
  const filters = [
    ['all', '전체', list.length],
    ['decided', '판정 완료', decidedQuestions],
    ['pass', '추천', passed.length],
    ['tie', '동점 검토', decisions['동점 검토'] || 0],
    ['average-tie', '평균 동점', list.filter(averageTie).length],
    ['applied', '수업 반영', Object.keys(appliedVersions()).length],
    ['rewrite', '재작성', decisions['재작성'] || 0],
    ...(reassessed.size ? [['reassessed', '재평가', reassessed.size]] : []),
    ['pending', '평가 대기', decisions['평가 대기'] || 0],
    ['approved', '승인', n],
    ...[1, 2, 3].map((p) => [String(p), p + '순위', list.filter((r) => r.priority === p).length]),
  ]
  return (
    title(
      '추천·승인',
      `${list.length}문항 중 ${decidedQuestions}개 판정 완료 · 추천 ${passed.length}개 (Claude안 ${decisions.Claude || 0}개, Codex안 ${decisions.Codex || 0}개)`,
    ) +
    `<p class="tip">두 모델이 모든 후보의 검토와 독립 풀이를 마친 문항만 판정합니다. 점수는 Claude / Codex 순서이며 각 20점 만점입니다. 가상 학습자 결과는 참고용입니다.${waiting ? ' 추천안 중 ' + waiting + '개는 가상 학습자 응답이 일부 남아 있습니다.' : ''}</p>` +
    box(
      row(
        '<h2>승인한 문항 ' + n + '개</h2>',
        '<div class="inline">' +
          button('승인본 JSON', 'data-approval-export ' + (!n ? 'disabled' : '')) +
          button(
            applying ? '검증 중…' : '승인본을 수업 파일에 반영',
            'data-apply ' + (!n || !evaluationToken || applying ? 'disabled' : ''),
            'btn primary',
          ) +
          '</div>',
      ) +
        '<p class="muted">승인은 이 브라우저에 저장됩니다. 수업 반영은 대시보드 생성 시 수업 파일과 일치한 수정안과 이번에 반영한 문항을 표시합니다. 커밋과 배포는 별도입니다.</p><p role="status" id="approval-message">' +
        esc(approvalMessage) +
        '</p>' +
        details(
          '추천 기준과 검토 순서',
          '<p>두 모델이 모두 17점 이상을 주고, 각 점수가 원본 이상이며 합계가 올라야 합니다. 중대 지적, 판정·정답 불일치 등 재검토 사유가 있으면 제외합니다. 두 후보가 통과하면 최저점, 합계 순으로 비교하며 동점은 직접 검토합니다. 가상 학습자 정답률은 참고 지표입니다.</p><p>1순위는 원문 점수가 두 모델 모두 12점 이하, 2순위는 그 외 재검토, 3순위는 수정입니다. 각 점수를 누르면 수정본, 평가 근거와 12종 풀이를 볼 수 있습니다.</p>',
        ),
    ) +
    box(
      '<div class="inline space">' +
        filters
          .map(([id, label, count]) =>
            button(
              label + ' ' + count,
              'data-shortlist="' + id + '" aria-pressed="' + (id === shortlist) + '"',
              id === shortlist ? 'btn primary' : 'btn',
            ),
          )
          .join('') +
        '</div>' +
        (shortlist === 'average-tie'
          ? '<p class="tip">두 수정안의 평균이 같은 문항입니다. 최저점이나 중대 오류 때문에 추천과 승인 가능 여부는 다를 수 있습니다. 각 점수를 눌러 수정안을 확인하세요.</p>'
          : '') +
        (shortlist === 'reassessed'
          ? '<p class="tip">재평가 열의 점수를 누르면 가장 최근에 다시 평가한 문항과 근거가 열립니다. 기존 추천은 첫 교차 평가 결과입니다.</p>'
          : '') +
        reviewRows(reassessed),
      'block',
    )
  )
}
document.addEventListener('click', async (e) => {
  const b = e.target.closest('button')
  if (!b) return
  const d = b.dataset
  if (d.shortlist) {
    shortlist = d.shortlist
    render('recommend')
  }
  if (d.approve && !applying) {
    const r = editorResult()
    if (!canApprove(r) || r.evaluationId !== d.approve) return
    const previous = selected()[r.before]
    if (previous?.approved === d.approve) delete previous.approved
    else {
      if (
        previous &&
        previous.id !== r.after.raw.id &&
        !confirm('기존 선택본을 이 버전으로 바꾸고 승인할까요?')
      )
        return
      selected()[r.before] = { ...proposed(item(r.before), d.approve), approved: d.approve }
    }
    approvalMessage = persist()
    editNavigate(r.before, d.approve, false)
  }
  if ('approvalExport' in d) {
    const url = URL.createObjectURL(
      new Blob([JSON.stringify(approvalsPayload(), null, 2)], { type: 'application/json' }),
    )
    const a = document.createElement('a')
    a.href = url
    a.download = 'approvals-' + db.id + '.json'
    a.click()
    setTimeout(() => URL.revokeObjectURL(url), 1500)
  }
  if ('apply' in d && !applying && evaluationToken) {
    const request = approvalsPayload()
    if (
      !request.approved.length ||
      !confirm(
        '승인한 ' +
          request.approved.length +
          '개를 로컬 수업 JSON에 반영할까요? 새 문항 ID로 바뀌며 이전 문항의 학습 이력을 승계하지 않습니다.\n' +
          request.approved.map((x) => x.before + ' → ' + x.after.id).join('\n'),
      )
    )
      return
    applying = true
    approvalMessage = '백엔드에서 수업과 채점을 검증하고 있습니다.'
    render('recommend')
    try {
      const result = await postCuration('apply', request)
      for (const row of request.approved) appliedByRun[request.run][row.before] = row.version
      approvalMessage = result.count + '개 반영 완료 · ' + result.files.join(', ')
    } catch (err) {
      approvalMessage = err.message
    } finally {
      applying = false
      if (page === 'recommend') render('recommend')
    }
  }
})
