// 1280 × 720 논리 좌표를 사용한다. 텍스트의 기준점은 세로 중앙이다.
import { font, mark } from './theme.js'
import { createCanvas, GlobalFonts, Path2D } from '@napi-rs/canvas'

if (process.env.FONT_DIR) GlobalFonts.loadFontsFromDir(process.env.FONT_DIR)
if (!GlobalFonts.has(font)) throw new Error('Pretendard TTF 폰트 경로를 FONT_DIR로 지정하세요.')
export const canvas = createCanvas(1920, 1080)
export const g = canvas.getContext('2d')
g.scale(1.5, 1.5)
g.lineJoin = 'round'
g.lineCap = 'round'

export const fit = (x) => Math.min(1, Math.max(0, x))
export const mix = (a, b, p) => a + (b - a) * p
export const ease = (t, start, len = 0.55) => {
  const p = fit((t - start) / len)
  return p * p * (3 - 2 * p)
}
export const pop = (t, start, len = 0.6) => {
  const q = fit((t - start) / len) - 1
  return 1 + q * q * (2.6 * q + 1.6)
}
export const wave = (t, length = 3) => Math.sin((2 * Math.PI * t) / length)
export function layer(x, y, scale, angle, fn, opacity = 1) {
  if (opacity <= 0 || scale < 0.001) return
  g.save()
  g.translate(x, y)
  g.rotate(angle)
  g.scale(scale, scale)
  g.globalAlpha *= fit(opacity)
  fn()
  g.restore()
}

function paint(color, stroke, width, path) {
  if (color) {
    g.fillStyle = color
    path ? g.fill(path) : g.fill()
  }
  if (stroke) {
    g.strokeStyle = stroke
    g.lineWidth = width
    path ? g.stroke(path) : g.stroke()
  }
}
export function box(x, y, w, h, r, color, stroke, width = 2) {
  g.beginPath()
  g.roundRect(x, y, w, h, r)
  paint(color, stroke, width)
}
export function oval(x, y, rx, ry, color, stroke, width = 2) {
  g.beginPath()
  g.ellipse(x, y, rx, ry, 0, 0, 2 * Math.PI)
  paint(color, stroke, width)
}
export const circle = (x, y, r, ...paint) => oval(x, y, r, r, ...paint)
export const path = (d, color, stroke, width = 2) => paint(color, stroke, width, new Path2D(d))
export function line(x1, y1, x2, y2, color, width = 2) {
  g.beginPath()
  g.moveTo(x1, y1)
  g.lineTo(x2, y2)
  paint(null, color, width)
}
export function gradient(x, y, u, v, ...colors) {
  const fill = g.createLinearGradient(x, y, u, v)
  colors.forEach((c, i) => fill.addColorStop(i / (colors.length - 1), c))
  return fill
}
export function type(str, x, y, size, color, weight = 750, align = 'center', max = 1200) {
  g.font = Math.round(weight / 100) * 100 + ' ' + size + 'px ' + font
  g.letterSpacing = -size * 0.027 + 'px'
  g.textBaseline = 'middle'
  g.textAlign = align
  g.fillStyle = color
  g.fillText(str, x, y - size * 0.02, max)
}
export function sparkle(x, y, s, color) {
  layer(x, y, s / 20, 0, () => path('M0 -20 Q2 -2 18 0 Q2 2 0 20 Q-2 2 -18 0 Q-2 -2 0 -20', color))
}
export function star(x, y, r, color, stroke, width) {
  layer(x, y, r / 30, 0, () =>
    path(
      'M-4 -27 Q0 -34 4 -27 L13 -13 L27 -10 Q34 -9 29 -3 L18 9 L19 25 Q19 31 13 28 L0 21 L-14 28 Q-20 31 -19 24 L-18 9 L-29 -3 Q-34 -9 -27 -10 L-12 -13Z',
      color,
      stroke,
      width,
    ),
  )
}
export function header(ink, title, notice) {
  g.drawImage(mark, 44, 27, 34, 34)
  type('Trade101', 85, 44, 24, ink, 900, 'left')
  line(201, 34, 201, 54, ink, 1)
  type(title, 222, 44, 21, ink, 700, 'left')
  type(notice, 1232, 44, 20, ink, 600, 'right')
}
export function subtitles(t, captions) {
  const cue = captions.find(([start, end]) => t >= start && t < end)
  if (!cue) return
  g.font = '600 32px ' + font
  g.letterSpacing = '0px'
  const w = Math.ceil(g.measureText(cue[2]).width) + 54
  box(640 - w / 2, 627, w, 62, 15, '#0d1124f2')
  type(cue[2], 640, 658, 32, '#ffffff', 600)
}
