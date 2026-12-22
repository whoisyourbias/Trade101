<script setup lang="ts">
import { computed } from 'vue'
import type { AnswerTarget, MaterialKind, MaterialRow } from '@/types/tutor'
import { formatMaterialValue, materialLayouts, visibleColumns } from './materialColumns'

const props = defineProps<{
  kind: MaterialKind
  rows: MaterialRow[]
  /** 화면 항목 선택형 답변의 선택 대상. 없으면 읽기 전용이다. */
  targets?: AnswerTarget[]
  selected?: string | null
  disabled?: boolean
}>()
const emit = defineEmits<{ select: [targetId: string] }>()

const layout = computed(() => materialLayouts[props.kind])
const sortedRows = computed(() => {
  const sort = layout.value.sort
  return sort === undefined ? props.rows : [...props.rows].sort(sort)
})
const columns = computed(() => visibleColumns(layout.value, props.rows))
const targetByCell = computed(() => new Map((props.targets ?? []).map((target) => [`${target.rowId}\u0000${target.field}`, target])))

function targetOf(row: MaterialRow, field: string) {
  return targetByCell.value.get(`${row.id}\u0000${field}`)
}

function choose(row: MaterialRow, field: string) {
  const target = targetOf(row, field)
  if (target !== undefined && !props.disabled) emit('select', target.id)
}
</script>

<template>
  <div v-if="layout.layout === 'card'" class="cards">
    <dl v-for="row in sortedRows" :key="row.id" class="card">
      <div v-for="column in columns" :key="column.field">
        <dt>{{ column.label }}</dt>
        <dd>
          <button
            v-if="targetOf(row, column.field)"
            type="button"
            class="cell-button"
            :class="{ selected: selected === targetOf(row, column.field)?.id }"
            :aria-pressed="selected === targetOf(row, column.field)?.id"
            :aria-label="targetOf(row, column.field)?.label"
            :disabled="disabled"
            :data-target="targetOf(row, column.field)?.id"
            @click="choose(row, column.field)"
          >{{ formatMaterialValue(row[column.field], column.format) }}</button>
          <template v-else>{{ formatMaterialValue(row[column.field], column.format) }}</template>
        </dd>
      </div>
    </dl>
  </div>
  <div v-else class="table-scroll">
    <table>
      <thead>
        <tr><th v-for="column in columns" :key="column.field" scope="col">{{ column.label }}</th></tr>
      </thead>
      <tbody>
        <tr v-for="row in sortedRows" :key="row.id" :class="row.side === 'SELL' ? 'sell' : row.side === 'BUY' ? 'buy' : undefined">
          <td v-for="column in columns" :key="column.field">
            <button
              v-if="targetOf(row, column.field)"
              type="button"
              class="cell-button"
              :class="{ selected: selected === targetOf(row, column.field)?.id }"
              :aria-pressed="selected === targetOf(row, column.field)?.id"
              :aria-label="targetOf(row, column.field)?.label"
              :disabled="disabled"
              :data-target="targetOf(row, column.field)?.id"
              @click="choose(row, column.field)"
            >{{ formatMaterialValue(row[column.field], column.format) }}</button>
            <template v-else>{{ formatMaterialValue(row[column.field], column.format) }}</template>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
</template>

<style scoped>
.table-scroll { overflow-x: auto; }
table { width: 100%; border-collapse: collapse; font-size: 0.9rem; }
th, td { padding: 0.4rem 0.6rem; border-bottom: 1px solid var(--line); text-align: right; white-space: nowrap; }
th { color: var(--muted); font-weight: 600; }
tr.sell td { background: #fff5f6; }
tr.buy td { background: #f3f7ff; }
.cards { display: grid; gap: 0.5rem; }
.card { display: grid; grid-template-columns: repeat(auto-fit, minmax(8rem, 1fr)); gap: 0.5rem; margin: 0; }
.card div { background: #fff; border: 1px solid var(--line); border-radius: 8px; padding: 0.5rem 0.75rem; }
dt { color: var(--muted); font-size: 0.8rem; }
dd { margin: 0.2rem 0 0; font-weight: 700; }
.cell-button {
  font: inherit; font-weight: 700; padding: 0.15rem 0.45rem; border-radius: 6px;
  border: 1px dashed var(--accent); background: #fff; color: var(--ink); cursor: pointer;
}
.cell-button.selected { background: var(--accent); color: #fff; border-style: solid; }
.cell-button.selected:hover:not(:disabled) { color: #fff; }
.cell-button:disabled { cursor: default; opacity: 0.7; }
</style>
