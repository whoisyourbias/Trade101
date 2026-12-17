<script setup lang="ts">
import { nextTick, onUnmounted, ref } from 'vue'
import type { IndicatorKind, IndicatorSettings, MaPeriod } from '@/types/stockDetail'
import { indicatorDefinitions, maPeriods } from '@/utils/chartIndicators'

type PanelKind = Exclude<IndicatorKind, 'MA'>
type Item = { label: string; checked: (settings: IndicatorSettings) => boolean; select: () => void }

const props = defineProps<{ settings: IndicatorSettings; disabled?: boolean }>()
const emit = defineEmits<{ toggleMa: [period: MaPeriod]; toggle: [kind: PanelKind] }>()
const open = ref(false)
const root = ref<HTMLElement>()
const trigger = ref<HTMLButtonElement>()
const itemElements = ref<HTMLElement[]>([])
const panelKeys = { BOLLINGER: 'bollinger', RSI: 'rsi', MACD: 'macd' } as const

const items: Item[] = [
  ...maPeriods.map(period => ({
    label: `MA${period}`, checked: (settings: IndicatorSettings) => settings.ma[period], select: () => emit('toggleMa', period),
  })),
  ...indicatorDefinitions.filter(definition => definition.kind !== 'MA').map(definition => {
    const kind = definition.kind as PanelKind
    return { label: definition.label, checked: (settings: IndicatorSettings) => settings[panelKeys[kind]], select: () => emit('toggle', kind) }
  }),
]

function closeOutside(event: PointerEvent) {
  if (!root.value?.contains(event.target as Node)) close(false)
}

async function show() {
  if (props.disabled) return
  if (open.value) {
    close(true)
    return
  }
  open.value = true
  document.addEventListener('pointerdown', closeOutside)
  await nextTick()
  itemElements.value[0]?.focus()
}

function close(restoreFocus: boolean) {
  open.value = false
  document.removeEventListener('pointerdown', closeOutside)
  if (restoreFocus) trigger.value?.focus()
}

function move(event: KeyboardEvent) {
  const elements = itemElements.value
  const current = elements.indexOf(document.activeElement as HTMLElement)
  if (event.key === 'Escape') {
    event.preventDefault()
    close(true)
  } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault()
    const step = event.key === 'ArrowDown' ? 1 : -1
    elements[(current + step + elements.length) % elements.length]?.focus()
  } else if (event.key === 'Home' || event.key === 'End') {
    event.preventDefault()
    elements[event.key === 'Home' ? 0 : elements.length - 1]?.focus()
  } else if (event.key === 'Tab') {
    close(false)
  }
}

function activate(event: KeyboardEvent, item: Item) {
  if (event.key !== ' ' && event.key !== 'Enter') return
  event.preventDefault()
  item.select()
}

onUnmounted(() => document.removeEventListener('pointerdown', closeOutside))
</script>

<template>
  <div ref="root" class="indicator-menu">
    <button ref="trigger" type="button" aria-haspopup="true" :aria-expanded="open" :aria-disabled="disabled || undefined"
      :aria-describedby="disabled ? 'indicator-menu-reason' : undefined" @click="show">보조지표</button>
    <span v-if="disabled" id="indicator-menu-reason" class="reason">이 주기에서는 보조지표를 제공하지 않습니다</span>
    <div v-if="open" role="menu" aria-label="보조지표" @keydown="move">
      <div v-for="item in items" :key="item.label" ref="itemElements" role="menuitemcheckbox" tabindex="-1"
        :aria-checked="item.checked(settings)" @click="item.select()" @keydown="activate($event, item)">
        <span class="check" aria-hidden="true"></span>{{ item.label }}
      </div>
    </div>
  </div>
</template>

<style scoped>
.indicator-menu { position:relative; display:flex; align-items:center; gap:.4rem; }
button[aria-disabled=true] { opacity:.5; cursor:not-allowed; }
.reason { font-size:.75rem; color:var(--muted); }
[role=menu] { position:absolute; top:calc(100% + 4px); right:0; z-index:5; min-width:11rem; padding:.3rem; background:white; border:1px solid var(--line); border-radius:10px; box-shadow:0 6px 18px #161d4020; }
[role=menuitemcheckbox] { display:flex; align-items:center; gap:.4rem; padding:.45rem .6rem; border-radius:6px; font-size:.85rem; cursor:pointer; }
[role=menuitemcheckbox]:hover,[role=menuitemcheckbox]:focus { background:var(--tint); color:var(--accent); outline:none; }
[role=menuitemcheckbox]:focus-visible { outline:2px solid var(--accent); }
.check { width:1rem; color:var(--accent); }
[aria-checked=true] .check::before { content:'✓'; }
</style>
