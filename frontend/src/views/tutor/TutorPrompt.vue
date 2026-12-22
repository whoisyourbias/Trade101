<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ text: string; info?: boolean }>()

const lines = computed(() => {
  // 문장 부호 뒤의 공백을 다음 문장에 남겨 원문과 소수점을 보존한다.
  const sentences = props.text.split(/(?<=[.?!])(?=\s)/u)
  const isPrompt = (sentence: string) => /(?:\?|세요\.)$/u.test(sentence.trimEnd())
  if (!props.info && !sentences.some(isPrompt)) return [{ text: props.text, emphasized: true }]
  return sentences.map((text) => ({ text, emphasized: !props.info && isPrompt(text) }))
})
</script>

<template>
  <span class="prompt">
    <template v-for="(line, index) in lines" :key="index">
      <strong v-if="line.emphasized">{{ line.text }}</strong>
      <span v-else>{{ line.text }}</span>
    </template>
  </span>
</template>

<style scoped>
.prompt { display: grid; min-width: 0; gap: 0.35rem; }
.prompt > span { color: #545970; font-size: 1rem; font-weight: 400; line-height: 1.55; }
strong {
  width: fit-content;
  max-width: 100%;
  padding: 0.35rem 0.7rem;
  border-radius: 6px;
  background: var(--tint);
  color: var(--ink);
  font-weight: 700;
  line-height: 1.45;
}
</style>
