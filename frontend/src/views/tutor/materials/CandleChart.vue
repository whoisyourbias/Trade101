<script setup lang="ts">
import { computed } from 'vue'
import type { MaterialRow } from '@/types/tutor'

/** 몇 개 행의 시가·고가·저가·종가를 작은 SVG 캔들로 그린다. 값은 표와 같은 서버 자료다. */
const props = defineProps<{ rows: MaterialRow[] }>()

const width = 56
const height = 140
const pad = 10

const candles = computed(() => {
  const rows = [...props.rows].sort((left, right) => String(left.date).localeCompare(String(right.date)))
  const values = rows.flatMap((row) => [Number(row.high), Number(row.low)])
  const max = Math.max(...values)
  const min = Math.min(...values)
  const scale = (value: number) => max === min ? height / 2 : pad + ((max - value) / (max - min)) * (height - pad * 2)
  return rows.map((row, index) => {
    const open = Number(row.open)
    const close = Number(row.close)
    return {
      id: row.id,
      x: index * width + width / 2,
      high: scale(Number(row.high)),
      low: scale(Number(row.low)),
      top: scale(Math.max(open, close)),
      bottom: scale(Math.min(open, close)),
      rising: close >= open,
      label: String(row.date),
    }
  })
})
</script>

<template>
  <svg
    class="candles"
    :viewBox="`0 0 ${Math.max(candles.length, 1) * width} ${height + 18}`"
    role="img"
    aria-label="캔들 차트. 정확한 값은 아래 표에서 확인하세요."
  >
    <g v-for="candle in candles" :key="candle.id" :class="candle.rising ? 'rise' : 'fall'">
      <line :x1="candle.x" :x2="candle.x" :y1="candle.high" :y2="candle.low" />
      <rect :x="candle.x - 9" :y="candle.top" width="18" :height="Math.max(candle.bottom - candle.top, 1)" />
      <text :x="candle.x" :y="height + 14" text-anchor="middle">{{ candle.label.slice(5) }}</text>
    </g>
  </svg>
</template>

<style scoped>
.candles { width: 100%; max-width: 22rem; height: auto; display: block; margin-bottom: 0.5rem; }
line { stroke-width: 1.5; }
.rise line, .rise rect { stroke: var(--rise); fill: var(--rise); }
.fall line, .fall rect { stroke: var(--fall); fill: var(--fall); }
text { fill: var(--muted); font-size: 10px; stroke: none; }
</style>
