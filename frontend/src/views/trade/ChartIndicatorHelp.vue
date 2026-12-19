<script setup lang="ts">
import { nextTick, onUnmounted, ref, watch } from 'vue'
import type { IndicatorKind } from '@/types/stockDetail'
import { indicatorGuideFooter, indicatorGuides } from '@/utils/indicatorGuides'

const props = defineProps<{ id: string; kind: IndicatorKind; open: boolean }>()
const emit = defineEmits<{ 'update:open': [open: boolean] }>()
const guide = indicatorGuides[props.kind]
const bubble = ref<HTMLElement>()
const flipped = ref(false)
const raised = ref(false)
let opening: ReturnType<typeof setTimeout> | undefined
let closing: ReturnType<typeof setTimeout> | undefined

function clearTimers() {
  clearTimeout(opening)
  clearTimeout(closing)
  opening = undefined
  closing = undefined
}

// 지나가는 마우스에 설명이 깜박이지 않도록 잠깐 머문 뒤 연다.
function enter() {
  clearTimers()
  if (!props.open) opening = setTimeout(() => emit('update:open', true), 150)
}

// '?'에서 말풍선으로 옮겨 가는 동안 닫히지 않게 조금 기다린다.
function leave() {
  clearTimers()
  closing = setTimeout(() => emit('update:open', false), 120)
}

function toggle() {
  clearTimers()
  emit('update:open', !props.open)
}

// 말풍선이 페이지를 늘리면 새로 생긴 스크롤바만큼 화면이 좁아져 '?'가 커서 밖으로 밀리고,
// 그 때문에 닫히면 스크롤바가 사라져 다시 열리는 일이 반복된다. 화면과 열기 전 페이지 안에 맞춘다.
watch(() => props.open, async open => {
  if (!open) return
  flipped.value = false
  raised.value = false
  const root = document.documentElement
  const pageBottom = root.scrollHeight - window.scrollY
  await nextTick()
  const box = bubble.value?.getBoundingClientRect()
  if (!box) return
  if (box.right > root.clientWidth) flipped.value = true
  if (box.bottom > Math.min(root.clientHeight, pageBottom)) raised.value = true
})
onUnmounted(clearTimers)
</script>

<template>
  <span class="help-mark" aria-hidden="true" :data-help="kind" @mouseenter="enter" @mouseleave="leave"
    @click.stop="toggle" @pointerdown.stop>?</span>
  <span :id="id" ref="bubble" role="tooltip" class="help-bubble" :class="{ open, flipped, raised }"
    @mouseenter="enter" @mouseleave="leave" @click.stop @pointerdown.stop>
    <strong>{{ guide.summary }}</strong>
    <span class="part"><b>읽는 법</b> {{ guide.howToRead }}</span>
    <span class="part"><b>주의</b> {{ guide.caution }}</span>
    <small>{{ indicatorGuideFooter }}</small>
  </span>
</template>

<style scoped>
.help-mark { display:inline-grid; place-items:center; width:16px; height:16px; margin-left:auto; border:1px solid var(--line); border-radius:50%; font-size:.68rem; font-weight:700; color:var(--muted); background:white; cursor:help; flex-shrink:0; }
.help-mark:hover { color:var(--accent); border-color:var(--accent); }
.help-bubble { position:absolute; clip:rect(0 0 0 0); clip-path:inset(50%); width:1px; height:1px; overflow:hidden; white-space:nowrap; }
.help-bubble.open { clip:auto; clip-path:none; width:280px; height:auto; overflow:visible; white-space:normal; top:0; left:calc(100% + 8px); z-index:6; display:flex; flex-direction:column; gap:.35rem; padding:.7rem .8rem; background:#1f2335; color:#f4f5fa; border-radius:8px; box-shadow:0 6px 18px #161d4030; font-size:.78rem; line-height:1.45; text-align:left; cursor:default; }
.help-bubble.open.flipped { left:auto; right:calc(100% + 8px); }
.help-bubble.open.raised { top:auto; bottom:0; }
.help-bubble strong { font-weight:600; }
.help-bubble b { color:#b9b2f0; font-weight:600; margin-right:.25rem; }
.help-bubble small { color:#a9adc0; font-size:.72rem; }
</style>
