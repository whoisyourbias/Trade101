<script setup lang="ts">
import { computed, nextTick, onUnmounted, ref } from 'vue'
import type { IndicatorGroup, IndicatorKind, IndicatorSettings, Interval, MaPeriod } from '@/types/stockDetail'
import { settingFields, type ToggleKind } from '@/stores/indicatorSettings'
import { indicatorAvailable, indicatorDefinitions, maPeriods } from '@/utils/chartIndicators'
import ChartIndicatorHelp from './ChartIndicatorHelp.vue'

type Item = {
  id: string
  label: string
  kind: IndicatorKind
  group: IndicatorGroup
  checked: (settings: IndicatorSettings) => boolean
  select: () => void
}

const props = defineProps<{ settings: IndicatorSettings; disabled?: boolean; interval?: Interval }>()
const emit = defineEmits<{ toggleMa: [period: MaPeriod]; toggle: [kind: ToggleKind] }>()
const open = ref(false)
const helpOpen = ref<string>()
const root = ref<HTMLElement>()
const trigger = ref<HTMLButtonElement>()
const itemElements: HTMLElement[] = []
const groupTitles: Record<IndicatorGroup, string> = { PRICE: '가격 위', VOLUME: '거래량', PANEL: '보조 패널' }

const items: Item[] = indicatorDefinitions.flatMap((definition): Item[] => {
  if (definition.kind === 'MA') {
    return maPeriods.map(period => ({
      id: `ma${period}`, label: `MA${period}`, kind: 'MA', group: definition.group,
      checked: (settings: IndicatorSettings) => settings.ma[period], select: () => emit('toggleMa', period),
    }))
  }
  const kind = definition.kind as ToggleKind
  return [{
    id: kind.toLowerCase(), label: definition.label, kind, group: definition.group,
    checked: (settings: IndicatorSettings) => settings[settingFields[kind]], select: () => emit('toggle', kind),
  }]
})
const groups = (Object.keys(groupTitles) as IndicatorGroup[]).map(group => ({
  group, title: groupTitles[group], items: items.filter(item => item.group === group),
}))

// 주기 때문에 못 쓰는 지표는 켜 둔 상태를 지우지 않고 선택만 막는다.
const unavailable = computed(() => new Set(items
  .filter(item => props.interval && !indicatorAvailable(item.kind, props.interval)).map(item => item.id)))

function describedBy(item: Item) {
  return [unavailable.value.has(item.id) ? `indicator-reason-${item.id}` : '', `indicator-help-${item.id}`].join(' ').trim()
}

function choose(item: Item) {
  if (!unavailable.value.has(item.id)) item.select()
}

function setHelp(item: Item, shown: boolean) {
  if (shown) helpOpen.value = item.id
  else if (helpOpen.value === item.id) helpOpen.value = undefined
}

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
  itemElements[0]?.focus()
}

function close(restoreFocus: boolean) {
  open.value = false
  helpOpen.value = undefined
  document.removeEventListener('pointerdown', closeOutside)
  if (restoreFocus) trigger.value?.focus()
}

function focusItem(index: number) {
  helpOpen.value = undefined
  itemElements[(index + itemElements.length) % itemElements.length]?.focus()
}

function move(event: KeyboardEvent) {
  const current = itemElements.indexOf(document.activeElement as HTMLElement)
  if (event.key === 'Escape') {
    event.preventDefault()
    // 열린 설명이 있으면 설명만 닫고 메뉴는 그대로 둔다.
    if (helpOpen.value) helpOpen.value = undefined
    else close(true)
  } else if (event.key === '?') {
    event.preventDefault()
    const item = items[current]
    if (item) setHelp(item, helpOpen.value !== item.id)
  } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault()
    focusItem(current + (event.key === 'ArrowDown' ? 1 : -1))
  } else if (event.key === 'Home' || event.key === 'End') {
    event.preventDefault()
    focusItem(event.key === 'Home' ? 0 : itemElements.length - 1)
  } else if (event.key === 'Tab') {
    close(false)
  }
}

function activate(event: KeyboardEvent, item: Item) {
  if (event.key !== ' ' && event.key !== 'Enter') return
  event.preventDefault()
  choose(item)
}

function remember(element: unknown, index: number) {
  if (element instanceof HTMLElement) itemElements[index] = element
}

onUnmounted(() => document.removeEventListener('pointerdown', closeOutside))
</script>

<template>
  <div ref="root" class="indicator-menu">
    <button ref="trigger" type="button" aria-haspopup="true" :aria-expanded="open" :aria-disabled="disabled || undefined"
      :aria-describedby="disabled ? 'indicator-menu-reason' : undefined" @click="show">보조지표</button>
    <span v-if="disabled" id="indicator-menu-reason" class="reason">이 주기에서는 보조지표를 제공하지 않습니다</span>
    <!-- 터치에는 마우스 벗어남이 없으므로 메뉴 안이라도 설명 바깥을 누르면 설명을 닫는다. '?'와 설명은 전파를 막는다. -->
    <div v-if="open" role="menu" aria-label="보조지표" @keydown="move" @pointerdown="helpOpen = undefined">
      <div v-for="section in groups" :key="section.group" role="group" :aria-labelledby="`indicator-group-${section.group}`">
        <div :id="`indicator-group-${section.group}`" class="group-title" aria-hidden="true">{{ section.title }}</div>
        <div v-for="item in section.items" :key="item.id" :ref="element => remember(element, items.indexOf(item))"
          role="menuitemcheckbox" tabindex="-1" :data-item="item.id" :aria-checked="item.checked(settings)"
          :aria-disabled="unavailable.has(item.id) || undefined" :aria-describedby="describedBy(item)"
          @click="choose(item)" @keydown="activate($event, item)">
          <span class="check" aria-hidden="true"></span>
          <span class="label">{{ item.label }}<span v-if="unavailable.has(item.id)" :id="`indicator-reason-${item.id}`"
            class="item-reason">1분·1시간봉에서만 제공합니다</span></span>
          <ChartIndicatorHelp :id="`indicator-help-${item.id}`" :kind="item.kind" :open="helpOpen === item.id"
            @update:open="shown => setHelp(item, shown)" />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.indicator-menu { position:relative; display:flex; align-items:center; gap:.4rem; }
button[aria-disabled=true] { opacity:.5; cursor:not-allowed; }
.reason { font-size:.75rem; color:var(--muted); }
[role=menu] { position:absolute; top:calc(100% + 4px); right:0; z-index:5; min-width:15rem; padding:.3rem; background:white; border:1px solid var(--line); border-radius:10px; box-shadow:0 6px 18px #161d4020; }
.group-title { padding:.45rem .6rem .2rem; font-size:.72rem; font-weight:600; color:var(--muted); }
[role=group] + [role=group] { border-top:1px solid var(--line); margin-top:.25rem; padding-top:.1rem; }
[role=menuitemcheckbox] { position:relative; display:flex; align-items:center; gap:.4rem; padding:.4rem .6rem; border-radius:6px; font-size:.85rem; cursor:pointer; }
[role=menuitemcheckbox]:hover,[role=menuitemcheckbox]:focus { background:var(--tint); color:var(--accent); outline:none; }
[role=menuitemcheckbox]:focus-visible { outline:2px solid var(--accent); }
[role=menuitemcheckbox][aria-disabled=true] { color:var(--muted); cursor:not-allowed; }
.label { display:flex; flex-direction:column; }
.item-reason { font-size:.7rem; color:var(--muted); }
.check { width:1rem; color:var(--accent); flex-shrink:0; }
[aria-checked=true] .check::before { content:'✓'; }
</style>
