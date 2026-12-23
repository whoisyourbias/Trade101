// 점검을 통과한 수업별 MP4 하나만 새 키로 게시한다. 기존 콘텐츠를 덮어쓰지 않는다.
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { readFileSync, writeFileSync, existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { strict as assert } from 'node:assert'
import { videoCatalog } from './lesson.js'

process.chdir(fileURLToPath(new URL('.', import.meta.url)))
const id = process.argv[2]
assert.match(id, /^\d-\d$/)
execFileSync(process.execPath, ['check.js', id], { stdio: 'inherit' })
const { default: lesson } = await import('./lessons/' + id + '.js')
const aws = (...args) =>
  execFileSync('aws', [...args, '--region', 'ap-northeast-2', '--output', 'json'], {
    encoding: 'utf8',
  })
const [stack] = JSON.parse(
  aws('cloudformation', 'describe-stacks', '--stack-name', 'trade101-tutor-video'),
).Stacks
assert(['CREATE_COMPLETE', 'UPDATE_COMPLETE'].includes(stack.StackStatus))
const { Origin, VideoBaseUrl } = Object.fromEntries(
  stack.Outputs.map((o) => [o.OutputKey, o.OutputValue]),
)
const path = '.local/' + id + '.mp4'
const body = readFileSync(path)
const digest = createHash('sha256').update(body).digest()
const file = digest.toString('hex') + '.mp4'
const key = 'tutorials/' + id + '/' + file
const checksum = digest.toString('base64')
const bucket = ['--bucket', Origin]
const matches = JSON.parse(aws('s3api', 'list-objects-v2', ...bucket, '--prefix', key))
if (!matches.Contents?.some((o) => o.Key === key)) {
  aws(
    's3api',
    'put-object',
    ...bucket,
    '--key',
    key,
    '--body',
    path,
    '--content-type',
    'video/mp4',
    '--if-none-match',
    '*',
    '--server-side-encryption',
    'AES256',
    '--checksum-sha256',
    checksum,
    '--cache-control',
    'public,max-age=31536000,immutable',
  )
}
const meta = JSON.parse(
  aws('s3api', 'head-object', ...bucket, '--key', key, '--checksum-mode', 'ENABLED'),
)
assert.equal(meta.ChecksumSHA256, checksum)
assert.equal(meta.ContentType, 'video/mp4')
const url = VideoBaseUrl + '/' + id + '/' + file
const resp = await fetch(url, { headers: { Range: 'bytes=0-1023' } })
assert.equal(resp.status, 206)
assert.equal(resp.headers.get('content-range'), 'bytes 0-1023/' + body.length)
assert.equal(resp.headers.get('content-type'), 'video/mp4')
assert(body.subarray(0, 1024).equals(Buffer.from(await resp.arrayBuffer())))
const catalog = existsSync(videoCatalog) ? JSON.parse(readFileSync(videoCatalog, 'utf8')) : {}
catalog['tutorial-' + id] = { url, seconds: lesson.seconds }
const ordered = Object.fromEntries(Object.entries(catalog).sort(([a], [b]) => a.localeCompare(b)))
writeFileSync(videoCatalog, JSON.stringify(ordered, null, 2) + '\n')
console.log(url)
