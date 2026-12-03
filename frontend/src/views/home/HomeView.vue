<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { getHealth } from '@/api/health'

const message = ref('확인 중...')

onMounted(async () => {
  try {
    const { status } = await getHealth()
    message.value = `서버 상태: ${status}`
  } catch {
    message.value = '서버 연결 실패'
  }
})
</script>

<template>
  <main>
    <h1>홈</h1>
    <p>{{ message }}</p>
  </main>
</template>
