<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { RouterLink, RouterView, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const logoutError = ref('')
const loggingOut = ref(false)
onMounted(() => {
  void auth.refresh().catch(() => undefined)
})

async function logout() {
  loggingOut.value = true
  logoutError.value = ''
  try {
    await auth.logout()
    await router.replace({ name: 'home' })
  } catch (error) {
    logoutError.value = error instanceof Error ? error.message : '로그아웃을 완료하지 못했습니다.'
  } finally {
    loggingOut.value = false
  }
}
</script>

<template>
  <header class="header" :class="{ home: $route.name === 'home' }">
    <strong class="brand">Trade101</strong>
    <nav class="nav">
      <RouterLink :to="{ name: 'home' }">홈</RouterLink>
      <RouterLink :to="{ name: 'trade' }">모의투자</RouterLink>
      <RouterLink :to="{ name: 'portfolio' }">포트폴리오</RouterLink>
      <RouterLink :to="{ name: 'account' }">계좌</RouterLink>
      <RouterLink :to="{ name: 'tutorial' }">이용 안내</RouterLink>
      <template v-if="auth.session.authenticated">
        <RouterLink :to="{ name: 'kiwoom-connection' }">연결 설정</RouterLink>
        <button type="button" :disabled="loggingOut" @click="logout">로그아웃</button>
      </template>
      <RouterLink v-else :to="{ name: 'login' }">로그인</RouterLink>
    </nav>
  </header>
  <div class="content">
    <p v-if="logoutError" role="alert">{{ logoutError }}</p>
    <RouterView />
  </div>
</template>

<style scoped>
.header {
  display: flex;
  align-items: center;
  gap: 2rem;
  padding: 0.75rem 1.5rem;
  border-bottom: 1px solid #ddd;
}

.brand {
  font-size: 1.25rem;
}

.nav {
  display: flex;
  flex-wrap: wrap;
  gap: 1rem;
}

.nav a.router-link-exact-active {
  font-weight: bold;
}

.content {
  padding: 1.5rem;
}

.header.home {
  background: linear-gradient(110deg, #39216e, #642bb3);
  color: white;
  padding: 0 max(16px, calc((100% - 1120px) / 2));
  min-height: 60px;
  gap: 24px;
}
.header.home .nav {
  align-items: center;
  gap: 22px;
  font-size: 14px;
  flex-wrap: nowrap;
  overflow: auto;
  white-space: nowrap;
}
.header.home a {
  padding: 15px 0;
  border-bottom: 3px solid transparent;
}
.header.home a:first-child {
  border-color: #fff;
}
.header.home + .content {
  padding: 0 16px 24px;
}
@media (max-width: 720px) {
  .header.home {
    display: block;
    padding-top: 14px;
  }
  .header.home .nav {
    gap: 18px;
  }
}
</style>
