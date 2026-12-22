import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h, ref } from 'vue'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { describe, expect, it } from 'vitest'
import TutorLeaveDialog from '../TutorLeaveDialog.vue'
import { useLeaveGuard } from '../useLeaveGuard'

const progress = ref(false)
let guard!: ReturnType<typeof useLeaveGuard>

const Guarded = defineComponent({
  setup() {
    guard = useLeaveGuard(() => progress.value)
    return () => h('div')
  },
})

async function setup() {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/tutorial', component: Guarded },
      { path: '/home', component: { render: () => h('div') } },
    ],
  })
  await router.push('/tutorial')
  const app = mount(RouterView, { global: { plugins: [router] }, attachTo: document.body })
  await flushPromises()
  return { router, app }
}

function beforeUnloadCanceled() {
  const event = new Event('beforeunload', { cancelable: true })
  window.dispatchEvent(event)
  return event.defaultPrevented
}

describe('튜토리얼 이탈 확인', () => {
  it('진행 기록이 없으면 확인 없이 이동한다', async () => {
    progress.value = false
    const { router, app } = await setup()
    await router.push('/home')
    expect(router.currentRoute.value.path).toBe('/home')
    expect(guard.confirming.value).toBe(false)
    app.unmount()
  })

  it('진행 중이면 확인을 받고, 머무르면 그대로, 나가면 이동한다', async () => {
    progress.value = true
    const { router, app } = await setup()
    expect(beforeUnloadCanceled()).toBe(true)

    const stayed = router.push('/home')
    await flushPromises()
    expect(guard.confirming.value).toBe(true)
    guard.stay()
    await stayed
    expect(router.currentRoute.value.path).toBe('/tutorial')

    const left = router.push('/home')
    await flushPromises()
    guard.leave()
    await left
    expect(router.currentRoute.value.path).toBe('/home')
    expect(beforeUnloadCanceled()).toBe(false)
    app.unmount()
  })

  it('세션 만료 이동은 확인 없이 통과한다', async () => {
    progress.value = true
    const { router, app } = await setup()
    guard.allowLeave()
    await router.push('/home')
    expect(router.currentRoute.value.path).toBe('/home')
    app.unmount()
  })
})

describe('이탈 확인 대화상자', () => {
  it('퀴즈 중에는 다시 열 수 없다고 알리고 선택을 전달한다', async () => {
    const dialog = mount(TutorLeaveDialog, { props: { inQuiz: true } })
    expect(dialog.text()).toContain('다시 열 수 없어요')
    await dialog.get('[data-test="stay"]').trigger('click')
    await dialog.get('[data-test="leave"]').trigger('click')
    expect(dialog.emitted('stay')).toHaveLength(1)
    expect(dialog.emitted('leave')).toHaveLength(1)
  })

  it('실습 중에는 처음부터 다시 시작한다고 알린다', () => {
    const dialog = mount(TutorLeaveDialog, { props: { inQuiz: false } })
    expect(dialog.text()).toContain('처음부터 다시 시작')
  })
})
