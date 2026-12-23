import {
  g,
  box,
  circle,
  line,
  type,
  layer,
  gradient,
  path,
  star,
  sparkle,
  ease,
  wave,
  pop,
  header,
} from './draw.js'
import { ink, purple, rose, blue, muted, border, tint } from './theme.js'
export { ink, purple, rose, blue, muted }
function title(t, scene, steps, key) {
  const { at: start, tag, lead: a, focus: b, step: active, extra } = scene
  const dt = start ? t - start : t + 0.6
  const k = ease(dt, 0, 0.4)
  layer(
    84,
    0,
    1,
    0,
    () => {
      line(0, 202, 41 * k, 202, key, 6)
      type(tag, 57, 202, 28, key, 800, 'left')
      type(a, 0, 296 + 15 * (1 - k), 66, ink, 850, 'left', 574)
      const p = ease(dt, 0.12, 0.4)
      layer(0, 392 + 16 * (1 - p), 1, 0, () => type(b, 0, 0, 68, key, 900, 'left', 576), p)

      if (extra) extra(t, key)
      else {
        for (const [i, label] of steps.entries()) {
          if (i) line(95 * i - 32, 501, 95 * i - 13, 501, border, 2)
          type(
            label,
            95 * i,
            501,
            23,
            active === i ? key : muted,
            active === i ? 800 : 500,
            'left',
            75,
          )
        }
      }
    },
    start === 0 ? 1 : 0.5 + 0.5 * k,
  )
}
export function touch(x, y, t, start) {
  const p = ease(t, start - 0.6, 0.6),
    end = ease(t, start + 0.3, 0.5)
  const size = ease(t, start, 0.65)
  layer(x, y, 1, 0, () => circle(0, 0, 5 + 36 * size, purple + '44', purple, 3), (1 - size) * p)
  layer(
    x + 53 * (1 - p),
    y + 48 * (1 - p),
    1 - 0.19 * Math.sin(size * Math.PI),
    -0.16,
    () => {
      path('M0 0 L4 50 L16 37 L26 58 L36 53 L25 32 L43 32 Z', ink, 'white', 4)
    },
    p * (1 - end),
  )
}

function rows(t, scene, key) {
  const { at, rows, highlight } = scene
  const height = 348 / rows.length
  const mid = 108 + (highlight + 0.5) * height
  for (const [i, [label, value]] of rows.entries()) {
    const y = 108 + (i + 0.5) * height
    const lit = i === highlight
    if (i) line(36, 108 + i * height, 414, 108 + i * height, border)
    if (lit) {
      const h = Math.min(height - 9, 94)
      box(24, y - h / 2, 402, h, 14, key + '0e', key, 2)
    }
    type(label, 42, y, 23, lit ? key : muted, lit ? 800 : 600, 'left', 165)
    const bump = lit ? 1 + 0.055 * Math.sin(ease(t, at + 0.35, 0.82) * Math.PI) : 1
    layer(409, y, bump, 0, () =>
      type(value, 0, 0, lit ? 33 : 29, lit ? key : ink, 850, 'right', 188),
    )
  }
  if (Number.isInteger(highlight)) touch(227, mid + 4, t, at + 0.93)
}

function appPanel(t, scene, key) {
  const { image, width, height, target } = scene.capture
  const { headline, note } = scene.app
  const top = (scene.fullPanel ? 21 : 109) + (headline ? 62 : 0)
  const bottom = 459 - (note ? 72 : 0)
  const scale = Math.min(396 / width, (bottom - top) / height, 1.65)
  const x = (450 - scale * width) / 2
  const y = (top + bottom - scale * height) / 2
  if (headline) type(headline, 225, top - 31, 32, ink, 850, 'center', 394)
  g.drawImage(image, x, y, width * scale, height * scale)
  if (target) {
    const left = x + scale * target.x,
      row = y + scale * target.y
    const w = scale * target.width,
      h = scale * target.height
    const p = ease(t, scene.at + 0.25, 0.35)
    layer(left, row, 1, 0, () => box(-2, -2, w + 4, h + 4, 8, purple + '0b', purple, 2.4), p)
    touch(left + w * 0.62, row + h * 0.69, t, scene.at + 1.02)
  }
  if (note) {
    const p = ease(t, scene.at + 0.58, 0.38)
    layer(
      225,
      427 + 8 * (1 - p),
      1,
      0,
      () => {
        box(-198, -30, 396, 60, 15, key + '10')
        type(note, 0, 0, 26, key, 800, 'center', 365)
      },
      p,
    )
  }
}

export function drawLesson(t, lesson) {
  box(0, 0, 1280, 720, 0, gradient(0, 0, 1280, 670, '#fcfcff', tint, '#dcd6ff'))
  for (let j = 0; j < 4; j++) circle(943, 348, 275 + j * 52 + 7 * wave(t, 7), null, '#ffffff80', 2)
  for (const [x, y, r] of [
    [697, 153, 16],
    [1194, 511, 21],
    [682, 521, 9],
    [1183, 191, 10],
  ]) {
    sparkle(x, y + 6 * wave(t + x, 5), r, purple + '80')
  }

  // 수업 제목에 실습의 숫자나 날짜가 있으면 다른 사례를 설명하는 영상에는 개념명을 쓴다.
  const heading = lesson.topic ? lesson.title.split(' ')[0] + '   ' + lesson.topic : lesson.title
  header(ink, heading, lesson.notice)
  const scene = lesson.scenes.findLast((s) => t >= s.at)
  const key = scene.tone === 'buy' ? rose : scene.tone === 'sell' ? blue : purple
  title(t, scene, lesson.steps, key)
  const start = scene.panelAt ?? scene.at
  const p = ease(t, start, 0.48)
  layer(945, 346 + 3 * wave(t, 5.5), 1, 0, () => {
    box(-229, -238, 458, 490, 34, '#503c9e15')
    box(-225, -240, 450, 480, 32, '#fff', '#ffffff', 3)
    layer(-225, -240, 1, 0, () => {
      if (!scene.fullPanel) {
        circle(62, 52, 27, purple)
        star(62, 51, 18, '#ffdc63')

        type(scene.subject ?? lesson.subject, 105, 52, 29, ink, 850, 'left', 166)
        type(scene.panel, 414, 52, 22, muted, 600, 'right', 139)
        line(31, 90, 419, 90, border)
      }
      layer(
        0,
        18 * (1 - p),
        1,
        0,
        () => {
          if (scene.app) appPanel(t, scene, key)
          else if (scene.draw) scene.draw(t, t - scene.at)
          else rows(t, scene, key)
        },
        start === 0 ? 1 : 0.3 + 0.7 * p,
      )
    })
  })
}
