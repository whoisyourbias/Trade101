<script setup lang="ts">
import { ref } from 'vue'
import { requestSignup, resendSignup } from '@/api/auth'
import { useAuthForm } from './useAuthForm'

const email = ref('')
const { pending, error, notice, submit } = useAuthForm()

async function send(resend: boolean) {
  await submit(async () => {
    const request = resend ? resendSignup : requestSignup
    notice.value = (await request(email.value)).message
  })
}
</script>

<template>
  <section class="member-panel">
    <h1>회원 가입</h1>
    <form aria-label="회원 가입" @submit.prevent="send(false)">
      <label for="signup-email">이메일</label>
      <input id="signup-email" v-model="email" type="email" autocomplete="email" required />
      <button type="submit" :disabled="pending">가입 확인 메일 보내기</button>
      <button type="button" :disabled="pending || !email" @click="send(true)">확인 메일 다시 받기</button>
    </form>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <RouterLink :to="{ name: 'login' }">로그인</RouterLink>
  </section>
</template>
