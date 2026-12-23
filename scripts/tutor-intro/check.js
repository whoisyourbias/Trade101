import { strict as assert } from 'node:assert'
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { readdirSync, readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { fps, vtt, mediaRoot, videoCatalog } from './lesson.js'
import { checkNarration } from './narration.js'

process.chdir(fileURLToPath(new URL('.', import.meta.url)))
const course = '../../backend/src/main/resources/tutor/tutorials'
const id = process.argv[2] ?? '1-1'
if (id === '--all') {
  // 게시된 수업을 기준으로 대본, 영상 목록, 검수본이 한 편씩 연결됐는지 확인한다.
  const catalog = JSON.parse(readFileSync(videoCatalog, 'utf8'))
  const ids = readdirSync(course)
    .filter((file) => file.endsWith('.json'))
    .map((file) => file.slice(0, -5))
    .sort()
  assert(ids.length)
  assert.deepEqual(Object.keys(catalog).sort(), ids)
  for (const key of ids) {
    assert.match(key, /^tutorial-\d-\d$/)
    const number = key.slice('tutorial-'.length)
    const { default: lesson } = await import('./lessons/' + number + '.js')
    const { seconds, url } = catalog[key]
    assert.equal(seconds, lesson.seconds)
    const hash = createHash('sha256')
      .update(readFileSync('.local/' + number + '.mp4'))
      .digest('hex')
    assert.equal(new URL(url).protocol, 'https:')
    assert.equal(new URL(url).pathname, '/tutorials/' + number + '/' + hash + '.mp4')
    const poster = mediaRoot + '/' + number + '/poster.jpg'
    execFileSync('ffmpeg', ['-v', 'error', '-xerror', '-i', poster, '-f', 'null', '-'])
    execFileSync(process.execPath, ['check.js', number], { stdio: 'inherit' })
  }
  console.log(ids.length, '개 수업 검증 완료')
  process.exit(0)
}
assert.match(id, /^\d-\d$/)
const { default: lesson } = await import('./lessons/' + id + '.js')
const { captions, seconds, steps, scenes } = lesson
const curriculum = JSON.parse(readFileSync(course + '/tutorial-' + id + '.json', 'utf8'))
assert.equal(lesson.title.replace(/\s+/g, ' '), id + ' ' + curriculum.title)
assert.equal(vtt(captions), readFileSync(mediaRoot + '/' + id + '/ko.vtt', 'utf8'))
assert(captions.length > 0)
captions.forEach(([start, end, text], i) => {
  assert(start >= (captions[i - 1]?.[1] ?? 0) && start < end && end <= seconds && text.trim())
})
assert.equal(scenes[0].at, 0)
assert(lesson.prepare || scenes.some((s) => s.app), '앱 화면 필요')
scenes.forEach(({ at, step, rows, draw, app }, i) => {
  assert(
    at > (scenes[i - 1]?.at ?? -1) && at < seconds && steps[step] && (rows?.length || draw || app),
  )
})
const path = '.local/' + id + '.mp4'
const data = JSON.parse(
  execFileSync('ffprobe', ['-v', 'error', '-of', 'json', '-show_streams', path]),
)
const [video, audio] = data.streams
assert.deepEqual(
  [video.codec_name, video.width, video.height, video.pix_fmt, video.avg_frame_rate],
  ['h264', 1920, 1080, 'yuv420p', fps + '/1'],
)
assert.equal(+video.nb_frames, Math.round(fps * seconds))
assert(Math.abs(+audio.duration - seconds) < 0.06)
assert.equal(audio.codec_name, 'aac')
assert.equal(audio.channels, 1)
assert.equal(+audio.sample_rate, 48000)
execFileSync('ffmpeg', ['-v', 'error', '-xerror', '-i', path, '-f', 'null', '-'])
const { loudness, peak } = checkNarration(path, captions)
console.log(
  id,
  video.nb_frames,
  'frames',
  captions.length,
  'cues',
  loudness,
  'LUFS',
  peak,
  'dBTP OK',
)
