<script setup lang="ts">
import { onMounted, ref } from 'vue'

defineProps<{ inQuiz: boolean }>()
const emit = defineEmits<{ leave: []; stay: [] }>()
const stayButton = ref<HTMLButtonElement | null>(null)
onMounted(() => stayButton.value?.focus())
</script>

<template>
  <div class="backdrop" @keydown.esc="emit('stay')">
    <section class="leave-dialog" role="alertdialog" aria-modal="true" aria-labelledby="leave-title" aria-describedby="leave-description">
      <h2 id="leave-title">지금 나가면 진행이 사라집니다</h2>
      <p id="leave-description">
        {{ inQuiz ? '제출하지 않은 퀴즈는 다시 열 수 없어요.' : '완료하기 전까지의 진행은 저장되지 않아 다음에 처음부터 다시 시작해요.' }}
      </p>
      <div class="actions">
        <button ref="stayButton" type="button" class="primary" data-test="stay" @click="emit('stay')">계속하기</button>
        <button type="button" class="secondary" data-test="leave" @click="emit('leave')">나가기</button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.backdrop { position: fixed; inset: 0; display: grid; place-items: center; padding: 1rem; background: rgb(20 22 35 / 40%); z-index: 20; }
.leave-dialog { width: min(100%, 26rem); padding: clamp(1rem, 3vw, 1.5rem); display: grid; gap: 0.75rem; background: #fff; border-radius: 14px; }
h2 { margin: 0; font-size: 1.15rem; }
p { margin: 0; color: var(--muted); line-height: 1.6; }
.actions { display: flex; gap: 0.5rem; justify-content: flex-end; }
button { padding: 0.55rem 1.1rem; border-radius: 8px; font: inherit; font-weight: 700; cursor: pointer; }
.primary { border: 0; background: var(--accent); color: #fff; }
.primary:hover:not(:disabled) { background: #4028a5; color: #fff; }
.secondary { border: 1px solid var(--line); background: #fff; color: var(--ink); }
</style>
