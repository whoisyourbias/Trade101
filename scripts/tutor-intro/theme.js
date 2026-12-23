import { readFileSync } from 'node:fs'
import { loadImage } from '@napi-rs/canvas'

const css = readFileSync(new URL('../../frontend/src/assets/main.css', import.meta.url), 'utf8')
function token(name) {
  const value = css.match(new RegExp('--' + name + ':\\s*(#[0-9a-fA-F]{6})\\s*;'))?.[1]
  if (!value) throw new Error('앱 기본 색상 확인 필요 --' + name)
  return value
}
export const ink = token('ink')
export const muted = token('muted')
export const purple = token('accent')
export const tint = token('tint')
export const border = token('line')
export const rose = token('rise')
export const blue = token('fall')
export const font = css.match(/font-family:\s*([^,;]+)/)?.[1]?.trim()
if (!font) throw new Error('기본 글꼴 누락')
export const mark = await loadImage(
  readFileSync(new URL('../../frontend/public/mark.svg', import.meta.url)),
)
