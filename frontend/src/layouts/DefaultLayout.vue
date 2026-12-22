<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { RouterLink, RouterView, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import StockSearchBox from '@/components/StockSearchBox.vue'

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
  <header class="header">
    <div class="bar">
      <RouterLink class="brand" to="/"
        ><img src="/mark.svg" width="34" height="34" alt="" />Trade101</RouterLink
      >
      <nav class="nav" aria-label="주 메뉴">
        <RouterLink :to="{ name: 'home' }">홈</RouterLink>
        <RouterLink :to="{ name: 'trade' }">모의투자</RouterLink>
        <RouterLink :to="{ name: 'portfolio' }">포트폴리오</RouterLink>
        <RouterLink :to="{ name: 'account' }">계좌</RouterLink>
        <RouterLink :to="{ name: 'tutor-home' }">AI 튜터</RouterLink>
        <RouterLink :to="{ name: 'tutorial' }">이용 안내</RouterLink>
      </nav>
      <StockSearchBox class="search" />
      <div class="actions">
        <template v-if="auth.session.authenticated">
          <RouterLink :to="{ name: 'kiwoom-connection' }">연결 설정</RouterLink>
          <button type="button" :disabled="loggingOut" @click="logout">로그아웃</button>
        </template>
        <RouterLink class="login" v-else :to="{ name: 'login' }">로그인</RouterLink>
      </div>
    </div>
  </header>
  <div class="content">
    <p v-if="logoutError" role="alert">{{ logoutError }}</p>
    <RouterView />
  </div>
</template>

<style scoped>
.header {
  background: white;
  border-bottom: 1px solid var(--line);
}
.bar,
.content {
  width: min(1160px, 94%);
  margin: auto;
}
.content {
  padding: clamp(1rem, 3vw, 2.25rem) 0 4rem;
}
.bar,
.nav,
.brand,
.actions {
  display: flex;
  align-items: center;
}
.brand {
  gap: 8px;
  font:
    800 23px Arial,
    sans-serif;
  letter-spacing: -0.055em;
  white-space: nowrap;
}
.nav {
  /* 1280px 이상은 넓은 간격을 쓰고, 좁아지면 메뉴 글자가 꺾이기 전에 간격부터 줄인다. */
  margin-left: clamp(1.2rem, 12vw - 77px, 5rem);
  gap: clamp(1rem, 7vw - 51px, 2.4rem);
  font-weight: 600;
  white-space: nowrap;
}
.nav a {
  padding: 1.5rem 0;
  border-bottom: 3px solid transparent;
}
.nav .router-link-active {
  border-color: currentColor;
  color: var(--accent);
}
.bar .search {
  margin-left: auto;
}
.actions {
  gap: 1rem;
  margin-left: 1rem;
  font-size: 0.88rem;
  color: var(--muted);
  white-space: nowrap;
}
.login {
  background: var(--accent);
  color: white;
  padding: 0.55rem 1.3rem;
  border-radius: 8px;
  font-weight: bold;
}
.login:hover {
  background: #4222ae;
}
@media (max-width: 880px) {
  .bar {
    flex-wrap: wrap;
    padding-top: 0.8rem;
  }
  .nav {
    order: 3;
    width: 100%;
    margin: 0.4rem 0 0;
    gap: 0.35rem;
    justify-content: space-between;
    font-size: clamp(0.8rem, 3.6vw, 0.96rem);
  }
  .nav a {
    padding: 0.72rem 0;
  }
  .bar .search {
    order: 4;
    width: 100%;
    margin: 0.2rem 0 0.7rem;
  }
  .actions {
    margin-left: auto;
    gap: 0.6rem;
    font-size: 0.81rem;
  }
  .actions button {
    font-size: inherit;
    padding: 0.5rem;
  }
  .brand {
    font-size: 20px;
  }
}
</style>
