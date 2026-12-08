import { ref } from 'vue'

export function useAuthForm() {
  const pending = ref(false)
  const error = ref('')
  const notice = ref('')

  async function submit(action: () => Promise<void>) {
    if (pending.value) return
    pending.value = true
    error.value = ''
    notice.value = ''
    try {
      await action()
    } catch (failure) {
      error.value = failure instanceof Error ? failure.message : '잠시 후 다시 시도해 주세요.'
    } finally {
      pending.value = false
    }
  }

  return { pending, error, notice, submit }
}

let capturedLink: { pathname: string; token: string } | undefined

export function captureAuthLink() {
  if (!['/auth/verify-email', '/auth/reset-password/confirm'].includes(window.location.pathname)) return
  const token = readLinkToken()
  if (token) capturedLink = { pathname: window.location.pathname, token }
}

export function takeLinkToken() {
  const captured = capturedLink
  capturedLink = undefined
  return captured?.pathname === window.location.pathname ? captured.token : readLinkToken()
}

function readLinkToken() {
  const { hash, pathname, search } = window.location
  const token = new URLSearchParams(hash.slice(1)).get('token') ?? ''
  if (token) {
    const state = window.history.state as { current?: string } | null
    window.history.replaceState(state ? { ...state, current: pathname + search } : null, '', pathname + search)
  }
  return token
}
