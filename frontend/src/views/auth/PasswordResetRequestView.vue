<script setup lang="ts">
import { ref } from 'vue'
import { requestPasswordReset } from '@/api/auth'
import { useAuthForm } from './useAuthForm'

const email = ref('')
const { pending, error, notice, submit } = useAuthForm()

async function request() {
  await submit(async () => {
    notice.value = (await requestPasswordReset(email.value)).message
  })
}
</script>

<template>
  <section class="member-panel">
    <h1>비밀번호 재설정</h1>
    <form aria-label="재설정 메일 요청" @submit.prevent="request">
      <label for="reset-email">이메일</label>
      <input id="reset-email" v-model="email" type="email" autocomplete="email" required />
      <button type="submit" :disabled="pending">재설정 메일 보내기</button>
    </form>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <RouterLink :to="{ name: 'login' }">로그인으로 돌아가기</RouterLink>
  </section>
</template>
