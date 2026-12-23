import { readdirSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { expect, it } from 'vitest'
import { introVideoFor, videoTime } from '../introVideo'

it('활성 수업 18개의 게시 주소, 길이와 같은 번호의 포스터·한국어 자막을 연결한다', () => {
  const lessons = resolve('../backend/src/main/resources/tutor/tutorials')
  const ids = readdirSync(lessons)
    .filter((name) => name.endsWith('.json'))
    .map((name) => JSON.parse(readFileSync(resolve(lessons, name), 'utf8')).id as string)
  expect(ids).toHaveLength(18)
  for (const id of ids) {
    const number = id.slice('tutorial-'.length)
    const video = introVideoFor(id)
    expect(video?.url).toContain('https://d3midbnymaeziq.cloudfront.net/tutorials/' + number + '/')
    expect(video?.seconds).toBeGreaterThan(0)
    expect(video?.poster).toContain('/' + number + '/poster.jpg')
    expect(video?.captions).toContain('/' + number + '/ko.vtt')
  }
})

it('게시한 영상이 없으면 실습으로 바로 진입할 수 있다', () => {
  expect(introVideoFor('tutorial-unknown')).toBeNull()
})

it('초 단위의 길이와 자막 시각을 분과 초로 표시한다', () => {
  expect(videoTime(65)).toBe('1:05')
  expect(videoTime(4.39)).toBe('0:04')
})
