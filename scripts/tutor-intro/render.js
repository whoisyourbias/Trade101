import { spawn, execFileSync } from 'node:child_process'
import { once } from 'node:events'
import { mkdirSync, writeFileSync, renameSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { canvas, g, subtitles } from './draw.js'
import { fps, mediaRoot, vtt } from './lesson.js'
import { drawLesson } from './template.js'
import { narrationArgs } from './narration.js'

process.chdir(fileURLToPath(new URL('.', import.meta.url)))
const [id, audio, ...samples] = process.argv.slice(2)
if (!/^\d-\d$/.test(id) || !audio) throw new Error('node render.js 1-1 .local/1-1.m4a')
const { default: lesson } = await import('./lessons/' + id + '.js')
const { captureLesson } = await import('./appPanels.js')
await captureLesson(lesson)
const { captions, seconds } = lesson
const media = mediaRoot + '/' + id
mkdirSync('.local', { recursive: true })
function frame(t) {
  g.save()
  drawLesson(t, lesson)
  subtitles(t, captions)
  g.restore()
}
if (audio === '--frames') {
  for (const time of samples) {
    frame(Number(time))
    writeFileSync('.local/' + id + '-' + time + '.png', canvas.toBuffer('image/png'))
  }
} else {
  const duration = +execFileSync('ffprobe', [
    '-v',
    'error',
    '-show_entries',
    'format=duration',
    '-of',
    'csv=p=0',
    audio,
  ])
  if (Math.abs(duration - seconds) > 0.06)
    throw new Error('음성과 영상 길이 불일치 ' + duration + ' / ' + seconds)
  console.time(id)
  const output = '.local/' + id + '-export.mp4'
  const aac = narrationArgs(audio)
  const ffmpeg = spawn(
    'ffmpeg',
    [
      '-loglevel',
      'error',
      '-y',
      '-f',
      'rawvideo',
      '-pixel_format',
      'rgba',
      '-video_size',
      '1920x1080',
      '-framerate',
      String(fps),
      '-i',
      'pipe:0',
      '-i',
      audio,
      '-c:v',
      'libx264',
      '-preset',
      'veryfast',
      '-crf',
      '17',
      '-pix_fmt',
      'yuv420p',
      '-vf',
      'scale=in_range=full:out_range=tv:out_color_matrix=bt709',
      '-colorspace',
      'bt709',
      '-color_trc',
      'bt709',
      '-color_primaries',
      'bt709',
      ...aac,
      '-movflags',
      '+faststart',
      output,
    ],
    { stdio: ['pipe', 'inherit', 'inherit'] },
  )
  const done = once(ffmpeg, 'close')
  for (let i = 0; i < Math.round(fps * seconds); i++) {
    frame(i / fps)
    if (!ffmpeg.stdin.write(canvas.data())) await once(ffmpeg.stdin, 'drain')
  }
  ffmpeg.stdin.end()
  const [code] = await done
  if (code !== 0) throw new Error('FFmpeg ' + code)
  mkdirSync(media, { recursive: true })
  writeFileSync(media + '/ko.vtt', vtt(captions))
  execFileSync('ffmpeg', [
    '-v',
    'error',
    '-ss',
    String(lesson.posterTime ?? 2),
    '-i',
    output,
    '-frames:v',
    '1',
    '-vf',
    'scale=1280:720',
    '-q:v',
    '2',
    '-y',
    media + '/poster.jpg',
  ])
  renameSync(output, '.local/' + id + '.mp4')
  console.timeEnd(id)
}
