<template>
  <section class="member-panel">
    <h1>서비스 이용 안내</h1>
    <p>홈에서는 인기 종목과 최근 시세를 볼 수 있습니다.</p>
    <p>모의투자, 포트폴리오, 계좌 기능을 이용하려면 로그인한 뒤 키움 모의투자 계좌를 연결하세요.</p>
    <RouterLink :to="{ name: 'home' }">홈에서 시세 보기</RouterLink>
  </section>
</template>
