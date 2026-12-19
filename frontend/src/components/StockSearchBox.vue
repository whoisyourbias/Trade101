<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { searchStocks } from '@/api/stock'
import type { StockSearchItem } from '@/types/stock'

// 입력이 멈춘 뒤에만 요청해 글자마다 검색하지 않는다.
const SEARCH_DELAY_MS = 250

const router = useRouter()
const query = ref('')
const items = ref<StockSearchItem[]>([])
const status = ref<'idle' | 'loading' | 'done' | 'error'>('idle')
const errorMessage = ref('')
const open = ref(false)
const activeIndex = ref(-1)
let timer: ReturnType<typeof setTimeout> | undefined
let controller: AbortController | undefined

const trimmed = computed(() => query.value.trim())
const showPanel = computed(() => open.value && trimmed.value !== '' && status.value !== 'idle')
const activeId = computed(() => (activeIndex.value >= 0 ? `stock-search-option-${activeIndex.value}` : undefined))

function cancelPending() {
  clearTimeout(timer)
  controller?.abort()
  controller = undefined
}

watch(trimmed, (value) => {
  cancelPending()
  activeIndex.value = -1
  if (value === '') {
    items.value = []
    status.value = 'idle'
    return
  }
  status.value = 'loading'
  open.value = true
  timer = setTimeout(() => void run(value), SEARCH_DELAY_MS)
})

async function run(value: string) {
  const current = new AbortController()
  controller = current
  try {
    const result = await searchStocks(value, current.signal)
    if (controller !== current) return
    items.value = result.items
    activeIndex.value = result.items.length > 0 ? 0 : -1
    status.value = 'done'
  } catch (error) {
    if (controller !== current) return
    items.value = []
    errorMessage.value = error instanceof Error ? error.message : '종목을 검색하지 못했습니다.'
    status.value = 'error'
  } finally {
    if (controller === current) controller = undefined
  }
}

function move(step: number) {
  if (!showPanel.value || items.value.length === 0) return
  const count = items.value.length
  activeIndex.value = (activeIndex.value + step + count) % count
}

function select(item: StockSearchItem) {
  cancelPending()
  query.value = ''
  open.value = false
  void router.push({ name: 'stock-detail', params: { stockCode: item.stockCode } })
}

function submit() {
  const item = items.value[activeIndex.value]
  if (showPanel.value && status.value === 'done' && item) select(item)
}

onBeforeUnmount(cancelPending)
</script>

<template>
  <div class="stock-search" @focusout="open = false">
    <input
      v-model="query"
      type="search"
      role="combobox"
      maxlength="40"
      placeholder="종목명 또는 종목코드"
      aria-label="종목 검색"
      aria-autocomplete="list"
      aria-controls="stock-search-results"
      :aria-expanded="showPanel"
      :aria-activedescendant="showPanel ? activeId : undefined"
      @focus="open = true"
      @keydown.down.prevent="move(1)"
      @keydown.up.prevent="move(-1)"
      @keydown.enter.prevent="submit"
      @keydown.esc="open = false"
    />
    <div v-if="showPanel" class="panel">
      <p v-if="status === 'loading'" class="note">검색 중…</p>
      <p v-else-if="status === 'error'" class="note" role="alert">{{ errorMessage }}</p>
      <p v-else-if="items.length === 0" class="note">일치하는 종목이 없습니다.</p>
      <ul v-else id="stock-search-results" role="listbox" aria-label="종목 검색 결과">
        <li
          v-for="(item, index) in items"
          :id="`stock-search-option-${index}`"
          :key="item.stockCode"
          role="option"
          :aria-selected="index === activeIndex"
          :class="{ active: index === activeIndex }"
          @mousedown.prevent="select(item)"
          @mouseenter="activeIndex = index"
        >
          <span class="name">{{ item.stockName }}</span>
          <span class="code">{{ item.stockCode }}</span>
          <span class="market">{{ item.market === 'KOSPI' ? '코스피' : '코스닥' }}</span>
        </li>
      </ul>
    </div>
  </div>
</template>

<style scoped>
.stock-search {
  position: relative;
  width: min(260px, 100%);
}
input {
  width: 100%;
  padding: 0.5rem 0.8rem;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: #f5f6fa;
  color: var(--ink);
  font: inherit;
  font-size: 0.88rem;
}
input:focus {
  outline: 2px solid var(--accent);
  outline-offset: -1px;
  background: white;
}
.panel {
  position: absolute;
  z-index: 20;
  top: calc(100% + 6px);
  left: 0;
  right: 0;
  min-width: 260px;
  max-height: 360px;
  overflow-y: auto;
  background: white;
  border: 1px solid var(--line);
  border-radius: 10px;
  box-shadow: 0 10px 28px rgb(24 25 48 / 12%);
}
.note {
  padding: 0.9rem 1rem;
  color: var(--muted);
  font-size: 0.86rem;
}
ul {
  margin: 0;
  padding: 0.3rem 0;
  list-style: none;
}
li {
  display: grid;
  grid-template-columns: 1fr auto auto;
  gap: 0.6rem;
  align-items: center;
  padding: 0.55rem 1rem;
  cursor: pointer;
  font-size: 0.9rem;
}
li.active {
  background: var(--tint);
}
.name {
  font-weight: 600;
  color: var(--ink);
}
.code,
.market {
  color: var(--muted);
  font-size: 0.8rem;
}
</style>
