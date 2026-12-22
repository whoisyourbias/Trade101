<script setup lang="ts">
import type { MaterialRow } from '@/types/tutor'
import { formatPercent } from '../tutorFormat'

/** 자산 비중을 가로 막대로 보여 준다. 막대 길이는 서버가 준 weight 값 그대로다. */
defineProps<{ rows: MaterialRow[] }>()
</script>

<template>
  <ul class="bars" aria-label="자산 비중">
    <li v-for="row in rows" :key="row.id">
      <span class="label">{{ row.time }} · {{ row.label }}</span>
      <span class="track"><span class="fill" :style="{ width: `${Math.min(Math.max(Number(row.weight), 0), 100)}%` }" /></span>
      <span class="value">{{ formatPercent(Number(row.weight)) }}</span>
    </li>
  </ul>
</template>

<style scoped>
.bars { list-style: none; margin: 0 0 0.5rem; padding: 0; display: grid; gap: 0.35rem; }
li { display: grid; grid-template-columns: minmax(8rem, 14rem) 1fr 4.5rem; gap: 0.5rem; align-items: center; font-size: 0.85rem; }
.track { background: var(--line); border-radius: 999px; height: 0.6rem; overflow: hidden; }
.fill { display: block; height: 100%; background: var(--accent); }
.value { text-align: right; font-weight: 700; }
</style>
