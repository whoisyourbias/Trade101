<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ApiError } from '@/api/errors'
import { connect, disconnect, getConnection } from '@/api/kiwoomConnection'
import { useAuthStore } from '@/stores/auth'
import type { ConnectionDetails } from '@/types/kiwoomConnection'

const auth = useAuthStore()
const router = useRouter()
const details = ref<ConnectionDetails>()
const loading = ref(true)
const pending = ref(false)
const appKey = ref('')
const secretKey = ref('')
const currentPassword = ref('')
const action = ref<'connect' | 'disconnect'>('connect')
const error = ref('')
const notice = ref('')
const connected = computed(() => details.value?.status === 'CONNECTED')

const nextActions: Record<string, string> = {
  CSRF_INVALID: '보안 확인을 갱신한 뒤 다시 제출해 주세요.',
  INVALID_INPUT: '입력한 앱키와 시크릿키 또는 현재 비밀번호를 확인해 주세요.',
  AUTH_RATE_LIMIT: '요청이 많습니다. 잠시 후 다시 시도해 주세요.',
  KIWOOM_CREDENTIAL_INVALID: '모의투자용 앱키와 시크릿키를 확인한 뒤 다시 입력해 주세요.',
  KIWOOM_IP_UNREGISTERED: '아래 서버 외부 IP를 복사해 키움의 허용 IP에 등록해 주세요.',
  KIWOOM_UPSTREAM_ERROR: '검증을 완료하지 못했습니다. 잠시 후 다시 시도해 주세요.',
  KIWOOM_RATE_LIMIT: '요청이 많습니다. 잠시 후 다시 시도해 주세요.',
  KIWOOM_CONNECTION_CONFLICT: '현재 연결 상태를 확인하고 사용할 수 있는 앱키를 입력해 주세요.',
  REAUTHENTICATION_FAILED: 'Trade101의 현재 비밀번호를 다시 입력해 주세요.',
}

function clear() {
  appKey.value = ''
  secretKey.value = ''
  currentPassword.value = ''
}

async function handle(failure: unknown) {
  if (failure instanceof ApiError && failure.code === 'AUTH_REQUIRED') {
    auth.clear()
    await router.replace({ name: 'login', query: { next: 'kiwoom-connection' } })
    return
  }
  error.value = failure instanceof ApiError
    ? (nextActions[failure.code] ?? '키움 연결을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.')
    : '키움 연결을 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.'
}

async function load() {
  loading.value = true
  try {
    details.value = await getConnection()
    auth.updateConnection(details.value.status)
    if (details.value.status === 'DISCONNECTED') action.value = 'connect'
    return true
  } catch (failure) {
    await handle(failure)
    return false
  } finally {
    loading.value = false
  }
}

async function retryStatus() {
  error.value = ''
  await load()
}

async function reconcileConnection() {
  if (await load()) {
    error.value = '변경 응답을 받지 못했습니다. 새로 조회한 연결 상태를 확인해 주세요.'
  } else {
    details.value = undefined
    error.value = '저장 결과를 확인하지 못했습니다. 연결 상태를 다시 확인해 주세요.'
  }
}

async function submit() {
  if (pending.value) return
  pending.value = true
  error.value = ''
  notice.value = ''
  const input = { appKey: appKey.value, secretKey: secretKey.value, currentPassword: currentPassword.value }
  clear()
  try {
    const result = action.value === 'disconnect' ? await disconnect(input.currentPassword) : await connect(input)
    if (details.value) details.value = { ...details.value, status: result.status }
    auth.updateConnection(result.status)
    notice.value = result.status === 'CONNECTED' ? '모의투자 계좌가 연결되었습니다.' : '연결을 삭제했습니다.'
    action.value = 'connect'
  } catch (failure) {
    if (failure instanceof ApiError && (
      failure.code === 'NETWORK_ERROR' || (failure.code === 'UNKNOWN_ERROR' && (failure.status ?? 0) >= 500)
    )) {
      await reconcileConnection()
    } else {
      await handle(failure)
      if (failure instanceof ApiError && failure.code === 'KIWOOM_CONNECTION_CONFLICT') await load()
    }
  } finally {
    pending.value = false
  }
}

async function copyIp() {
  const ip = details.value?.serverEgressIp
  if (!ip) return
  try {
    await navigator.clipboard.writeText(ip)
    notice.value = '서버 외부 IP를 복사했습니다.'
  } catch {
    notice.value = '복사할 수 없습니다. 표시된 IP를 선택해 복사해 주세요.'
  }
}

function select(next: typeof action.value) {
  clear()
  error.value = ''
  notice.value = ''
  action.value = next
}

onMounted(load)
onUnmounted(clear)
</script>

<template>
  <section class="member-panel wide">
    <h1>키움 모의투자 연결</h1>
    <p v-if="loading" role="status">연결 상태를 확인하는 중입니다.</p>
    <template v-else-if="details">
      <p>계좌 상태 <strong>{{ connected ? '연결됨' : '미연결' }}</strong></p>
      <ol>
        <li><a href="https://openapi.kiwoom.com/" target="_blank" rel="noopener noreferrer">키움 REST API 홈페이지</a>에서 모의투자 앱키와 시크릿키를 발급받으세요.</li>
        <li>
          키움 API 사용신청 화면에 Trade101 서버 외부 IP를 등록하세요.
          <div v-if="details.serverEgressIp" class="member-actions">
            <code>{{ details.serverEgressIp }}</code>
            <button type="button" @click="copyIp">IP 복사</button>
          </div>
          <span v-else>서버 외부 IP가 아직 설정되지 않았습니다.</span>
        </li>
      </ol>
      <div v-if="connected" class="member-actions">
        <button type="button" :disabled="pending" :aria-pressed="action === 'connect'" @click="select('connect')">키 교체</button>
        <button type="button" :disabled="pending" :aria-pressed="action === 'disconnect'" @click="select('disconnect')">키 삭제</button>
      </div>
      <form aria-label="키움 연결 설정" @submit.prevent="submit">
        <template v-if="action === 'connect'">
          <label for="kiwoom-app-key">앱키</label>
          <input id="kiwoom-app-key" v-model="appKey" type="password" autocomplete="off" required />
          <label for="kiwoom-secret-key">시크릿키</label>
          <input id="kiwoom-secret-key" v-model="secretKey" type="password" autocomplete="off" required />
        </template>
        <label for="kiwoom-current-password">현재 Trade101 비밀번호</label>
        <input id="kiwoom-current-password" v-model="currentPassword" type="password" autocomplete="current-password" required />
        <button type="submit" :class="{ danger: action === 'disconnect' }" :disabled="pending">
          {{ pending ? '처리 중' : action === 'disconnect' ? '연결 삭제 확인' : connected ? '검증하고 교체' : '검증하고 연결' }}
        </button>
      </form>
    </template>
    <button v-else type="button" @click="retryStatus">상태 다시 확인</button>
    <p v-if="notice" role="status">{{ notice }}</p>
    <p v-if="error" role="alert">{{ error }}</p>
  </section>
</template>
