<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { confirmSignup } from '@/api/auth'
import { takeLinkToken, useAuthForm } from './useAuthForm'

const router = useRouter()
let token = takeLinkToken()
const password = ref('')
const hasToken = ref(Boolean(token))
const { pending, error, submit } = useAuthForm()
onUnmounted(() => { token = ''; password.value = '' })

async function confirm() {
  await submit(async () => {
    const entered = password.value
    password.value = ''
    await confirmSignup(token, entered)
    token = ''
    await router.replace({ name: 'login', query: { confirmed: '1' } })
  })
}
</script>

<template>
  <section class="member-panel">
    <h1>이메일 확인 및 비밀번호 설정</h1>
    <form v-if="hasToken" aria-label="이메일 확인" @submit.prevent="confirm">
      <label for="signup-password">비밀번호 (15~128자)</label>
      <input id="signup-password" v-model="password" type="password" autocomplete="new-password" required />
      <button type="submit" :disabled="pending">가입 완료</button>
    </form>
    <p v-else role="alert">가입 확인 메일에서 링크를 열어 주세요.</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <RouterLink :to="{ name: 'signup' }">확인 메일 다시 받기</RouterLink>
  </section>
</template>
