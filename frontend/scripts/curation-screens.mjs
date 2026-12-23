// 배포 화면과 같은 Vue 컴포넌트에서 제출 전 보이는 값만 읽는다.
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { readFileSync, writeFileSync } from 'node:fs'
import { json } from 'node:stream/consumers'
import { resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import vue from '@vitejs/plugin-vue'
import { JSDOM } from 'jsdom'
import { createServer } from 'vite'
import { h } from 'vue'
import { renderToString } from 'vue/server-renderer'

const root = fileURLToPath(new URL('../', import.meta.url))
const name = process.argv[2]
assert.match(name, /^\d{4}-\d\d-\d\d-v\d+$/)
const run = resolve(root, '../docs/verification/tutor-curation/runs', name)
const read = (file) => JSON.parse(readFileSync(file, 'utf8'))
const { commit } = read(resolve(run, 'manifest.json'))
assert.match(commit, /^[0-9a-f]{40}$/)
const entries = read(resolve(root, '../backend/build/reports/tutor-curation/entries.json'))
const server = await createServer({
  root,
  configFile: false,
  plugins: [vue()],
  resolve: { alias: { '@': resolve(root, 'src') } },
  server: { middlewareMode: true, hmr: false, watch: null },
  optimizeDeps: { noDiscovery: true },
})
const texts = (el, selector) =>
  Array.from(el.querySelectorAll(selector), (n) => n.textContent.trim())
const pairs = (el) => Array.from(el.querySelectorAll('dl > div'), (row) => texts(row, 'dt,dd'))
function table(el) {
  return {
    headers: texts(el, 'thead th'),
    rows: Array.from(el.querySelectorAll('tbody tr'), (row) => texts(row, 'th,td')),
  }
}
function account(el) {
  const available = texts(el, '.available > *')
  const fields = [available, ...pairs(el)]
  assert.equal(fields.length, 9)
  return { fields, holdings: table(el), notes: texts(el, '.note'), pendingOrders: texts(el, 'li') }
}
function material(el, step) {
  const card = !!el.querySelector('.cards')
  const cells = card ? Array.from(el.querySelectorAll('dl'), pairs) : []
  const values = card
    ? {
        headers: cells[0].map((pair) => pair[0]),
        rows: cells.map((row) => row.map((pair) => pair[1])),
      }
    : table(el)
  const selection = []
  const targets = step.answerSpec.targets ?? []
  const rows = el.querySelectorAll(card ? 'dl' : 'tbody tr')
  rows.forEach((row, r) =>
    row.querySelectorAll(card ? 'dd' : 'td').forEach((cell, c) => {
      const button = cell.querySelector('[data-target]')
      if (!button) return
      const n = targets.findIndex((t) => t.id === button.dataset.target)
      assert(n >= 0)
      selection.push({ row: r, column: c, option: n + 1 })
    }),
  )
  assert.deepEqual(
    selection.map((s) => s.option).sort((a, b) => a - b),
    targets.map((_, n) => n + 1),
  )
  return {
    kind: step.material.kind,
    source: el.querySelector('[data-test=material-source]').textContent,
    title: el.querySelector('figcaption strong').textContent,
    notice: el.querySelector('figcaption .hint')?.textContent ?? '',
    card,
    ...values,
    selection,
  }
}
const variants = process.argv.includes('--variants') ? await json(process.stdin) : null
const screens = {}
try {
  const load = async (component) =>
    (await server.ssrLoadModule('/src/views/tutor/' + component + '.vue')).default
  const panel = await load('TutorStepPanel')
  const portfolio = await load('TutorPortfolio')
  for (const code of new Set(Object.keys(entries).map((key) => key.split('/')[0]))) {
    const path = 'backend/src/main/resources/tutor/tutorials/tutorial-' + code + '.json'
    const lesson = JSON.parse(
      execFileSync('git', ['show', commit + ':' + path], { cwd: root, encoding: 'utf8' }),
    )
    const active = read(resolve(root, '..', path))
    if (variants || process.argv.includes('--check')) {
      // 이전 회차의 지문은 고정 커밋에서 읽고 진입 잔고는 교체 후 같은 위치의 실습과 연결한다.
      assert.deepEqual(active.scenario, lesson.scenario)
      assert.equal(active.steps.length, lesson.steps.length)
      for (const [index, step] of lesson.steps.entries()) {
        const current = active.steps[index]
        if (step.type !== 'ANSWER' || step.id === current.id) {
          assert.deepEqual(current, step)
          continue
        }
        assert.equal(current.id.replace(/-r[0-9a-f]{12}$/, ''), step.id)
        for (const field of ['type', 'tick', 'concept', 'guided'])
          assert.equal(current[field], step[field])
      }
    } else {
      assert.deepEqual(lesson, active)
    }
    const targets = variants
      ? Object.entries(variants)
          .filter(([, v]) => v.before.startsWith(code + '/'))
          .map(([name, v]) => [
            name,
            lesson.steps.findIndex((s) => code + '/' + s.id === v.before),
            v.after,
          ])
      : lesson.steps.map((step, n) => [code + '/' + step.id, n, step])
    for (const [name, stepIndex, step] of targets) {
      assert(stepIndex >= 0)
      const key = code + '/' + active.steps[stepIndex].id
      const entryPortfolio = entries[key]
      assert(entryPortfolio, key)
      const stocks = lesson.scenario.stocks
      const props = {
        step,
        stepIndex,
        stepCount: lesson.steps.length,
        stocks,
        entryPortfolio,
        lastResult: null,
        inputError: '',
        retryError: '',
        pending: false,
        canAdvance: false,
        isLastStep: stepIndex === lesson.steps.length - 1,
      }
      const html = await renderToString(
        h(panel, props, { default: () => h(portfolio, { portfolio: entryPortfolio, stocks }) }),
      )
      const dom = JSDOM.fragment(html)
      const prices = Array.from(dom.querySelectorAll('.prices li'), (li) =>
        texts(li, 'span,strong'),
      )
      assert.equal(prices.length, stocks.length)
      const screen = { prices, account: account(dom.querySelector('.tutor-portfolio')) }
      if (step.material) screen.material = material(dom.querySelector('.material'), step)
      screens[name] = screen
    }
  }
  if (variants) {
    assert.deepEqual(Object.keys(screens).sort(), Object.keys(variants).sort())
    process.stdout.write(JSON.stringify(screens))
  } else {
    assert.equal(Object.keys(screens).length, Object.keys(entries).length)
    const target = resolve(run, 'screens.json')
    const output = JSON.stringify(screens, null, 2) + '\n'
    if (process.argv.includes('--check')) assert.equal(readFileSync(target, 'utf8'), output)
    else writeFileSync(target, output)
    console.log(name, Object.keys(screens).length, '단계 화면 대조 완료')
  }
} finally {
  await server.close()
}
