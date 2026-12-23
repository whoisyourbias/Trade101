<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { videoTime } from './introVideo'

const props = defineProps<{
  cues: readonly { start: number; text: string }[]
  elapsed: number
  unavailable: boolean
  disabled: boolean
  visible: boolean
}>()
defineEmits<{ seek: [start: number] }>()
const follow = ref(true)
const list = ref<HTMLElement>()
const current = computed(() => {
  const next = props.cues.findIndex((cue) => cue.start > props.elapsed)
  return next < 0 ? props.cues.length - 1 : Math.max(0, next - 1)
})

// 키보드로 다른 문장을 탐색하는 동안에는 초점이 화면 밖으로 밀리지 않게 한다.
watch(
  [current, follow, () => props.visible],
  () => {
    const panel = list.value
    if (!props.visible || !follow.value || !panel || panel.querySelector(':focus-visible')) return
    const row = panel.children[current.value] as HTMLElement | undefined
    if (row) panel.scrollTop = row.offsetTop - panel.clientHeight / 3
  },
  { flush: 'post' },
)
</script>

<template>
  <aside aria-label="한국어 자막">
    <header>
      <h2>한국어 자막</h2>
      <button
        v-if="cues.length && !unavailable"
        type="button"
        role="switch"
        :aria-checked="follow"
        @click="follow = !follow"
      >
        자동 스크롤
      </button>
    </header>
    <p v-if="unavailable" role="status">
      자막 목록을 불러오지 못했어요. 영상 안의 자막을 확인해 주세요.
    </p>
    <p v-else-if="!cues.length" role="status">자막을 불러오고 있어요.</p>
    <div v-else ref="list" class="lines">
      <button
        v-for="(line, index) in cues"
        :key="line.start"
        type="button"
        :aria-current="index === current ? 'true' : undefined"
        :disabled="disabled"
        @click="$emit('seek', line.start)"
      >
        <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
          <path
            v-if="index === current"
            d="M2 6v5m4-8v10m4-8v6m4-7v9"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
          />
        </svg>
        <time>{{ videoTime(line.start) }}</time>
        <span>{{ line.text }}</span>
      </button>
    </div>
  </aside>
</template>

<style scoped>
aside {
  display: flex;
  flex-direction: column;
  gap: 0.75rem;
  min-height: 0;
}
header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.5rem;
}
h2 {
  margin: 0;
  font-size: 1.2rem;
}
button {
  border: 0;
  background: none;
}
[role='switch'] {
  display: flex;
  align-items: center;
  gap: 0.5rem;
  padding: 0.45rem 0;
  color: var(--muted);
  font-size: 0.84rem;
}
[role='switch']::after {
  content: '';
  width: 2.3rem;
  height: 1.32rem;
  border-radius: 1rem;
  background: radial-gradient(circle at 0.68rem, white 0.45rem, transparent 0.5rem), var(--muted);
}
[aria-checked='true']::after {
  background:
    radial-gradient(circle at calc(100% - 0.68rem), white 0.45rem, transparent 0.5rem),
    var(--accent);
}
p {
  color: var(--muted);
}
.lines {
  position: relative;
  overflow: auto;
  flex: 1;
  padding-right: 0.4rem;
  scrollbar-width: thin;
  scrollbar-color: #b0b4c7 #f2f3fa;
}
.lines button {
  display: grid;
  align-items: baseline;
  grid-template-columns: 16px 2.65rem 1fr;
  gap: 0.45rem;
  width: 100%;
  padding: 0.85rem 0.6rem;
  text-align: left;
  font-size: 0.98rem;
  line-height: 1.55;
  font-weight: 500;
  border-radius: 0;
  border-bottom: 1px solid var(--line);
}
.lines button:focus-visible {
  outline-offset: -3px;
}
time {
  font-size: 0.89rem;
  color: var(--muted);
  font-weight: 600;
}
svg {
  align-self: start;
  margin-top: 0.24rem;
}
.lines button[aria-current] {
  background: var(--tint);
  color: var(--accent);
  font-weight: 750;
  border-color: transparent;
  border-radius: 8px;
}
[aria-current] time {
  color: inherit;
}
@media (max-width: 850px) {
  aside {
    max-height: 15rem;
    gap: 0.3rem;
  }
  .lines button {
    font-size: 0.92rem;
    grid-template-columns: 16px 2.15rem 1fr;
    padding: 0.68rem 0.3rem;
  }
}
</style>
