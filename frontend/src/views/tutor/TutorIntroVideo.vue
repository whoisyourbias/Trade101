<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { videoTime, type IntroVideo } from './introVideo'
import TutorVideoTranscript from './TutorVideoTranscript.vue'

const props = defineProps<{
  media: IntroVideo
  title: string
  visible: boolean
  reviewing: boolean
}>()
defineEmits<{ close: [] }>()

const player = ref<HTMLVideoElement>()
const frame = ref<HTMLElement>()
const track = ref<HTMLTrackElement>()
const playButton = ref<HTMLButtonElement>()
const elapsed = ref(0)
const playing = ref(false)
const loading = ref(false)
const ended = ref(false)
const failed = ref(false)
const muted = ref(false)
const rate = ref(1)
const fullscreenError = ref(false)
const cues = shallowRef<{ start: number; text: string }[]>([])
const captionsFailed = ref(false)
const playLabel = computed(() =>
  failed.value ? '다시 시도' : ended.value ? '다시 재생' : playing.value ? '일시 정지' : '재생',
)

function readTrack() {
  const lines = track.value?.track?.cues
  cues.value = lines
    ? Array.from(lines, (cue) => ({ start: cue.startTime, text: (cue as VTTCue).text }))
    : []
  captionsFailed.value = !cues.value.length
}

onMounted(() => {
  // 자막이 이미 영상에 들어 있으므로 WebVTT는 옆의 문장 목록에만 사용한다.
  if (track.value?.track) {
    track.value.track.mode = 'hidden'
    if (track.value.readyState === HTMLTrackElement.LOADED) readTrack()
  }
})

function pause() {
  player.value?.pause()
  fullscreenError.value = false
  loading.value = false
}
watch(
  () => props.visible,
  (visible) => {
    if (!visible) pause()
  },
)
onBeforeUnmount(pause)

function setPlayback(state: 'playing' | 'paused' | 'ended') {
  playing.value = state === 'playing'
  ended.value = state === 'ended'
  if (!playing.value) loading.value = false
}

function fail() {
  failed.value = true
  loading.value = false
  playing.value = false
}

function seek(seconds: number) {
  const video = player.value
  if (!video || failed.value) return
  if (video.networkState === HTMLMediaElement.NETWORK_EMPTY) video.load()
  elapsed.value = Math.max(0, Math.min(seconds, props.media.seconds))
  video.currentTime = elapsed.value
  ended.value = false
}

async function play() {
  const video = player.value
  if (!video || !props.visible) return
  fullscreenError.value = false
  if (failed.value) {
    failed.value = false
    elapsed.value = 0
    video.load()
    video.playbackRate = rate.value
  } else if (ended.value) seek(0)
  loading.value = true
  try {
    await video.play()
    if (!props.visible) video.pause()
  } catch (error) {
    if (!(error instanceof DOMException && error.name === 'AbortError')) fail()
  } finally {
    loading.value = false
  }
}

function toggle() {
  if (failed.value || player.value?.paused) void play()
  else pause()
}

function jump(seconds: number) {
  seek(seconds)
  void play()
}

function changeSpeed() {
  const speeds = [0.75, 1, 1.25, 1.5, 2]
  rate.value = speeds[speeds.indexOf(rate.value) + 1] ?? 0.75
  if (player.value) player.value.playbackRate = rate.value
}

async function fullscreen() {
  fullscreenError.value = false
  try {
    if (document.fullscreenElement) await document.exitFullscreen()
    else if (frame.value?.requestFullscreen) await frame.value.requestFullscreen()
    else {
      const video = player.value as HTMLVideoElement & { webkitEnterFullscreen?: () => void }
      if (video.webkitEnterFullscreen) video.webkitEnterFullscreen()
      else fullscreenError.value = true
    }
  } catch {
    fullscreenError.value = true
  }
}

defineExpose({ focus: () => playButton.value?.focus(), restart: () => jump(0), pause })
</script>

<template>
  <section v-show="visible" class="intro surface" :aria-label="title + ' 개념 영상'">
    <div ref="frame" class="player">
      <div class="screen">
        <video
          ref="player"
          :src="media.url"
          :poster="media.poster"
          :aria-label="title + ' 개념 영상'"
          preload="none"
          playsinline
          :muted="muted"
          @play="setPlayback('playing')"
          @playing="loading = false"
          @waiting="loading = playing"
          @canplay="loading = false"
          @pause="setPlayback('paused')"
          @ended="setPlayback('ended')"
          @timeupdate="elapsed = player?.currentTime ?? 0"
          @error="fail"
        >
          <track
            v-if="media.captions"
            ref="track"
            kind="captions"
            srclang="ko"
            label="한국어"
            :src="media.captions"
            @load="readTrack"
            @error="captionsFailed = true"
          />
        </video>
        <div v-if="failed" role="alert">
          <strong>영상을 재생할 수 없어요.</strong>
          <span>영상을 건너뛰고 실습할 수 있어요.</span>
          <button type="button" @click="play">다시 시도</button>
        </div>
        <button
          v-else
          type="button"
          class="overlay"
          tabindex="-1"
          :aria-label="'영상 ' + playLabel"
          @click="toggle"
        >
          <span v-if="loading || ended" role="status">{{
            ended ? '다시 재생' : '영상 불러오는 중'
          }}</span>
        </button>
        <p v-if="fullscreenError" class="notice" role="status">전체 화면을 사용할 수 없어요.</p>
      </div>
      <div class="controls">
        <button
          ref="playButton"
          type="button"
          :aria-label="playLabel"
          :title="playLabel"
          @click="toggle"
        >
          <svg viewBox="0 0 24 24" aria-hidden="true" fill="currentColor">
            <path
              :d="
                playing
                  ? 'M5 4h5v16H5zM14 4h5v16h-5z'
                  : 'M6 4a1 1 0 0 1 1.5-.86l13 8a1 1 0 0 1 0 1.72l-13 8A1 1 0 0 1 6 20z'
              "
            />
          </svg>
        </button>
        <span class="time"
          >{{ videoTime(elapsed) }} <span>/ {{ videoTime(media.seconds) }}</span></span
        >
        <input
          type="range"
          min="0"
          :max="media.seconds"
          step="0.1"
          :value="elapsed"
          aria-label="재생 위치"
          :aria-valuetext="videoTime(elapsed)"
          :disabled="failed"
          :style="{ '--progress': (elapsed / media.seconds) * 100 + '%' }"
          @input="seek(($event.target as HTMLInputElement).valueAsNumber)"
          @keydown.left.prevent="seek(elapsed - 5)"
          @keydown.right.prevent="seek(elapsed + 5)"
        />
        <button
          type="button"
          :aria-label="muted ? '소리 켜기' : '소리 끄기'"
          @click="muted = !muted"
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M11 4 5 9H2v6h3l6 5z" />
            <path :d="muted ? 'M16 9l6 6m0-6-6 6' : 'M15 8a6 6 0 0 1 0 8M18 5a10 10 0 0 1 0 14'" />
          </svg>
        </button>
        <button type="button" :aria-label="'재생 속도 ' + rate + '배'" @click="changeSpeed">
          {{ rate }}×
        </button>
        <button type="button" aria-label="전체 화면 전환" @click="fullscreen">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M3 9V4h5m8 0h5v5m0 6v5h-5m-8 0H3v-5" />
          </svg>
        </button>
      </div>
    </div>
    <div class="reading">
      <button class="enter" type="button" data-test="enter-practice" @click="$emit('close')">
        {{ reviewing ? '실습으로 돌아가기' : '바로 실습하기' }}
        <svg aria-hidden="true" viewBox="0 0 24 24"><path d="M4 12h16m-7-7 7 7-7 7" /></svg>
      </button>
      <TutorVideoTranscript
        :cues="cues"
        :elapsed="elapsed"
        :visible="visible"
        :unavailable="!media.captions || captionsFailed"
        :disabled="failed"
        @seek="jump"
      />
    </div>
  </section>
</template>

<style scoped>
.intro {
  display: grid;
  grid-template-columns: minmax(0, 1.63fr) minmax(19rem, 1fr);
  gap: clamp(1rem, 2vw, 1.6rem);
  padding: clamp(0.8rem, 1.6vw, 1.5rem);
}
.player {
  display: flex;
  flex-direction: column;
  background: #17182f;
  border-radius: 10px;
  overflow: hidden;
  align-self: start;
}
.screen {
  position: relative;
  aspect-ratio: 16/9;
}
.player:fullscreen .screen {
  flex: 1;
  min-height: 0;
  aspect-ratio: auto;
}
video,
.overlay,
[role='alert'] {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
}
video {
  object-fit: contain;
}
.overlay {
  background: transparent;
  border: 0;
}
.overlay span {
  color: white;
  background: #14142ce6;
  border-radius: 8px;
  padding: 0.5rem 0.85rem;
}
.notice {
  position: absolute;
  inset: 0 0 auto;
  background: #14142ce6;
  text-align: center;
  color: white;
  padding: 0.5rem;
  font-size: 0.85rem;
  pointer-events: none;
}
[role='alert'] {
  display: grid;
  place-content: center;
  justify-items: center;
  text-align: center;
  gap: 0.45rem;
  color: white;
  background: #17182ff5;
  font-size: 0.94rem;
}
[role='alert'] button {
  color: var(--accent);
}
.controls {
  display: flex;
  align-items: center;
  padding: 0.3rem 0.5rem;
  gap: 0.4rem;
  font-size: 0.87rem;
  color: white;
}
.controls button {
  display: grid;
  place-items: center;
  border: 0;
  color: white;
  background: transparent;
  min-width: 2.2rem;
  min-height: 2.35rem;
  padding: 0.25rem;
}
.controls button:hover {
  background: #ffffff24;
  color: white;
}
.controls :focus-visible {
  outline: 2px solid white;
  outline-offset: -2px;
}
svg {
  width: 1.27rem;
  height: 1.27rem;
}
svg:not([fill]) {
  stroke: currentColor;
  stroke-width: 2;
  stroke-linecap: round;
  stroke-linejoin: round;
  fill: none;
}
.time {
  white-space: nowrap;
}
.time span {
  color: #c9cadc;
}
input {
  flex: 1;
  width: 0;
  appearance: none;
  accent-color: white;
  height: 2rem;
  margin: 0 0.35rem;
  cursor: pointer;
  border: 0;
  background: linear-gradient(to right, white var(--progress), #60617a var(--progress)) center /
    100% 4px no-repeat;
}
.reading {
  display: flex;
  flex-direction: column;
  gap: 1rem;
  height: 0;
  min-height: 100%;
  padding-left: 1rem;
  border-left: 1px solid var(--line);
}
.reading aside {
  flex: 1;
  order: -1;
}
.enter {
  display: flex;
  gap: 0.8rem;
  align-items: center;
  justify-content: center;
  background: var(--accent);
  color: white;
  padding: 0.8rem;
  font-size: 1.08rem;
  border: 0;
  font-weight: 750;
}
.enter:hover:not(:disabled) {
  background: #4028a5;
  color: white;
}
@media (max-width: 850px) {
  .intro {
    grid-template-columns: minmax(0, 1fr);
    gap: 0.75rem;
  }
  .reading {
    border: 0;
    padding: 0;
    height: auto;
    min-height: 0;
    gap: 0.75rem;
  }
  .reading aside {
    flex: auto;
    order: 0;
  }
  .controls {
    font-size: 0.78rem;
    padding: 0.15rem;
    gap: 0.1rem;
  }
  .controls button {
    min-width: 1.85rem;
    font-size: 0.77rem;
  }
}
</style>
