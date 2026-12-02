<script setup lang="ts">
import { RouterLink, RouterView } from 'vue-router'
</script>

<template>
  <header class="header">
    <strong class="brand">Trade101</strong>
    <nav class="nav">
      <RouterLink :to="{ name: 'home' }">홈</RouterLink>
      <RouterLink :to="{ name: 'trade' }">모의투자</RouterLink>
      <RouterLink :to="{ name: 'portfolio' }">포트폴리오</RouterLink>
      <RouterLink :to="{ name: 'account' }">계좌</RouterLink>
    </nav>
  </header>
  <div class="content">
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
  gap: 1rem;
}

.nav a.router-link-exact-active {
  font-weight: bold;
}

.content {
  padding: 1.5rem;
}
</style>
