/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** 개발 서버 전용 튜터 모의 응답. 쉼표 목록: home,report */
  readonly VITE_TUTOR_MOCKS?: string
}
