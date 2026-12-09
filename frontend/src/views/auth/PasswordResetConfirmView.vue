<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { confirmPasswordReset } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import { takeLinkToken, useAuthForm } from './useAuthForm'

const auth = useAuthStore()
const router = useRouter()
let token = takeLinkToken()
const hasToken = ref(Boolean(token))
const password = ref('')
const { pending, error, submit } = useAuthForm()
onUnmounted(() => { token = ''; password.value = '' })

async function confirm() {
  await submit(async () => {
    const entered = password.value
    password.value = ''
    await confirmPasswordReset(token, entered)
    token = ''
    auth.clear()
    await router.replace({ name: 'login', query: { reset: '1' } })
  })
}
</script>

<template>
  <section class="member-panel">
    <h1>새 비밀번호 설정</h1>
    <form v-if="hasToken" aria-label="새 비밀번호 설정" @submit.prevent="confirm">
      <label for="reset-password">새 비밀번호 (15~128자)</label>
      <input id="reset-password" v-model="password" type="password" autocomplete="new-password" required />
      <button type="submit" :disabled="pending">비밀번호 변경</button>
    </form>
    <p v-else role="alert">재설정 메일에서 링크를 열어 주세요.</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <RouterLink :to="{ name: 'password-reset' }">재설정 메일 다시 받기</RouterLink>
  </section>
</template>
