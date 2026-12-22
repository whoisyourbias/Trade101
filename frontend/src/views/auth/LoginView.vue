<script setup lang="ts">
import { onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useAuthForm } from './useAuthForm'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const email = ref('')
const password = ref('')
const { pending, error, submit } = useAuthForm()
onUnmounted(() => { password.value = '' })

async function login() {
  await submit(async () => {
    const entered = password.value
    password.value = ''
    const onboarding = await auth.login(email.value, entered)
    const next = route.query.next
    if (onboarding) {
      await router.replace({ name: 'kiwoom-onboarding' })
    } else if (next === 'stock-detail' && typeof route.query.stockCode === 'string' && /^[0-9A-Z]{6}$/.test(route.query.stockCode)) {
      await router.replace({ name: 'stock-detail', params: { stockCode: route.query.stockCode } })
    } else if (next === 'tutor-tutorial' && typeof route.query.tutorialId === 'string' && route.query.tutorialId.trim() !== '') {
      await router.replace({ name: 'tutor-tutorial', params: { tutorialId: route.query.tutorialId } })
    } else if (next !== 'stock-detail' && next !== 'tutor-tutorial' && typeof next === 'string' && router.getRoutes().some((candidate) => candidate.name === next && candidate.meta.requiresAuth)) {
      await router.replace({ name: next })
    } else {
      await router.replace({ name: 'home' })
    }
  })
}
</script>

<template>
  <section class="member-panel">
    <h1>로그인</h1>
    <p v-if="route.query.confirmed === '1'" role="status">이메일 확인이 완료되었습니다.</p>
    <p v-if="route.query.reset === '1'" role="status">비밀번호를 바꿨습니다. 새 비밀번호로 로그인해 주세요.</p>
    <p v-if="route.query.expired === '1'" role="status">로그인이 만료되어 진행하던 튜토리얼을 이어 갈 수 없습니다. 로그인하면 처음부터 다시 시작합니다.</p>
    <form aria-label="로그인" @submit.prevent="login">
      <label for="login-email">이메일</label>
      <input id="login-email" v-model="email" type="email" autocomplete="username" required />
      <label for="login-password">비밀번호</label>
      <input id="login-password" v-model="password" type="password" autocomplete="current-password" required />
      <button type="submit" :disabled="pending">로그인</button>
    </form>
    <p v-if="error" role="alert">{{ error }}</p>
    <div class="member-actions">
      <RouterLink :to="{ name: 'signup' }">회원 가입</RouterLink>
      <RouterLink :to="{ name: 'password-reset' }">비밀번호 재설정</RouterLink>
    </div>
  </section>
</template>
