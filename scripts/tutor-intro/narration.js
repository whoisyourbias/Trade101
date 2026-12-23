import { execFileSync, spawnSync } from 'node:child_process'
import { strict as assert } from 'node:assert'

// 1-1의 최종 재생 음량을 기준으로 삼는다. 모노 변환 뒤 계측하고 AAC 압축 여유를 둔다.
const target = -20.8
const normalize = 'aformat=channel_layouts=mono,loudnorm=I=' + target + ':TP=-2.5:LRA=9'

function measure(path, filter) {
  const result = spawnSync(
    'ffmpeg',
    ['-hide_banner', '-nostats', '-xerror', '-i', path, '-vn', '-af', filter, '-f', 'null', '-'],
    { encoding: 'utf8' },
  )
  if (result.status !== 0) throw new Error(result.stderr)
  return result.stderr
}

export function narrationArgs(path) {
  if (path.endsWith('.m4a')) return ['-c:a', 'copy']
  const report = measure(path, normalize + ':print_format=json')
  const m = JSON.parse(report.slice(report.lastIndexOf('{'), report.lastIndexOf('}') + 1))
  const filter = [
    normalize,
    'measured_I=' + m.input_i,
    'measured_TP=' + m.input_tp,
    'measured_LRA=' + m.input_lra,
    'measured_thresh=' + m.input_thresh,
    'offset=' + m.target_offset,
  ].join(':')
  return ['-af', filter, '-ac', '1', '-ar', '48000', '-c:a', 'aac', '-b:a', '160k']
}

export function checkNarration(path, captions) {
  const report = measure(path, 'ebur128=peak=true:framelog=verbose,silencedetect=noise=-48dB:d=1.5')
  const loudness = Number(report.match(/\bI:\s*([-\d.]+) LUFS/)?.[1])
  const peak = Number(report.match(/Peak:\s*([-\d.]+) dBFS/)?.[1])
  assert(Math.abs(loudness - target) <= 1, path + ' 내레이션 음량 ' + loudness)
  assert(peak <= -1, path + ' 최대 피크 ' + peak)
  assert(!report.includes('silence_start:'), path + ' 1.5초 이상 무음')
  // 기본 출력 한도 1 MiB는 8 kHz 모노 16비트 음원 약 65초에 해당한다.
  const rate = 8000
  const until = captions.at(-1)[1]
  const pcm = execFileSync(
    'ffmpeg',
    [
      '-v',
      'error',
      '-i',
      path,
      '-vn',
      '-t',
      String(until),
      '-ar',
      String(rate),
      '-ac',
      '1',
      '-f',
      's16le',
      '-',
    ],
    { maxBuffer: 2 * rate * (Math.ceil(until) + 1) },
  )
  for (const [start, end, text] of captions) {
    const clip = pcm.subarray(2 * Math.round(start * rate), 2 * Math.round(end * rate))
    let sum = 0
    for (let i = 0; i < clip.length; i += 2) sum += (clip.readInt16LE(i) / 32768) ** 2
    assert(10 * Math.log10(sum / (clip.length / 2)) > -42, path + ' 발화 누락 확인 ' + text)
  }
  return { loudness, peak }
}
