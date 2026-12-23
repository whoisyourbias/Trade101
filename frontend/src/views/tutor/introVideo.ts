import manifest from '../../../../scripts/tutor-intro/media/introVideos.json'

interface PublishedVideo {
  url: string
  seconds: number
}

export interface IntroVideo extends PublishedVideo {
  poster?: string
  captions?: string
}

const videos: Record<string, PublishedVideo | undefined> = manifest
const assets = import.meta.glob<string>(
  '../../../../scripts/tutor-intro/media/*/{poster.jpg,ko.vtt}',
  {
    eager: true,
    import: 'default',
    query: '?url&no-inline',
  },
)

export function introVideoFor(tutorialId: string): IntroVideo | null {
  const video = videos[tutorialId]
  if (!video?.url) return null
  const folder = '../../../../scripts/tutor-intro/media/' + tutorialId.replace(/^tutorial-/, '')
  return { ...video, poster: assets[folder + '/poster.jpg'], captions: assets[folder + '/ko.vtt'] }
}

export function videoTime(seconds: number): string {
  return Math.floor(seconds / 60) + ':' + String(Math.floor(seconds % 60)).padStart(2, '0')
}
