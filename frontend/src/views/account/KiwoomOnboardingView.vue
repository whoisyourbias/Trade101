<template>
  <section class="member-panel">
    <h1>키움 모의투자 계좌 연결</h1>
    <p>본인의 모의투자 계좌를 연결하면 개인 투자 기능을 이용할 수 있습니다.</p>
    <div class="member-actions">
      <RouterLink :to="{ name: 'kiwoom-connection' }">키 등록하기</RouterLink>
      <RouterLink :to="{ name: 'home' }">지금은 건너뛰기</RouterLink>
    </div>
  </section>
</template>
