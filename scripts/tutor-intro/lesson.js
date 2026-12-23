export const fps = 30
export const mediaRoot = './media'
export const videoCatalog = mediaRoot + '/introVideos.json'
export function vtt(captions) {
  const time = (s) => new Date(s * 1000).toISOString().slice(11, 23)
  return (
    'WEBVTT\n\n' +
    captions.map(([s, e, line]) => time(s) + ' --> ' + time(e) + '\n' + line + '\n').join('\n')
  )
}
