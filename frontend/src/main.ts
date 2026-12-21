import './assets/main.css'

import { createApp } from 'vue'
import { createPinia } from 'pinia'

import App from './App.vue'
import router from './router'

const app = createApp(App)

app.use(createPinia())
app.use(router)

if (import.meta.env.DEV && import.meta.env.VITE_TUTOR_MOCKS) {
  // 개발 서버에서만 튜터 모의 응답을 켠다. 빌드에서는 이 분기가 제거된다.
  void import('./api/tutorMocks')
    .then(({ installTutorMocks }) => installTutorMocks(import.meta.env.VITE_TUTOR_MOCKS))
    .finally(() => app.mount('#app'))
} else {
  app.mount('#app')
}
