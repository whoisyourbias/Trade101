import { onBeforeUnmount, onMounted, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'

/**
 * 진행 기록이 화면에만 있을 때 이탈 전에 확인을 받는다.
 * 라우트 이동은 화면 대화상자로, 새로고침·창 닫기는 브라우저 기본 확인으로 막는다.
 */
export function useLeaveGuard(shouldConfirm: () => boolean) {
  const confirming = ref(false)
  let decide: ((leave: boolean) => void) | undefined
  let bypass = false

  onBeforeRouteLeave(() => {
    if (bypass || !shouldConfirm()) return true
    confirming.value = true
    return new Promise<boolean>((resolve) => { decide = resolve })
  })

  function settle(leave: boolean) {
    confirming.value = false
    decide?.(leave)
    decide = undefined
  }

  function onBeforeUnload(event: BeforeUnloadEvent) {
    if (bypass || !shouldConfirm()) return
    event.preventDefault()
    event.returnValue = ''
  }

  onMounted(() => window.addEventListener('beforeunload', onBeforeUnload))
  onBeforeUnmount(() => {
    window.removeEventListener('beforeunload', onBeforeUnload)
    settle(false)
  })

  return {
    confirming,
    leave: () => settle(true),
    stay: () => settle(false),
    /** 세션 만료로 로그인 화면에 보낼 때처럼 확인 없이 떠나야 할 때 쓴다. */
    allowLeave: () => { bypass = true },
  }
}
