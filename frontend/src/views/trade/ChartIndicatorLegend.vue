<script setup lang="ts">
import type { IndicatorLegendEntry } from '@/utils/chartIndicators'

defineProps<{ entries: IndicatorLegendEntry[]; inProgress?: boolean }>()
</script>

<template>
  <ul class="indicator-legend" aria-label="보조지표 값">
    <li v-for="entry in entries" :key="entry.group">
      <span class="swatch" :style="{ background: entry.color }" aria-hidden="true"></span>
      <strong>{{ entry.group }}</strong>
      <span v-if="entry.note">{{ entry.note }}</span>
      <span v-for="(item, index) in entry.items" v-else :key="index">
        <template v-if="index"> · </template><template v-if="item.name">{{ `${item.name} ` }}</template>{{ item.value ?? '계산 구간 부족' }}
      </span>
      <em v-if="inProgress && !entry.note">진행 중</em>
    </li>
  </ul>
</template>

<style scoped>
.indicator-legend { display:flex; flex-wrap:wrap; gap:.25rem 1rem; margin:0 0 .5rem; padding:0; list-style:none; font-size:.78rem; color:var(--muted); }
li { display:flex; align-items:center; gap:.3rem; }
strong { color:var(--ink); font-weight:600; }
.swatch { width:10px; height:3px; border-radius:2px; }
em { font-style:normal; color:var(--accent); }
</style>
