import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter, type Router } from 'vue-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/api/errors'
import { getTutorHome } from '@/api/tutor'
import type { TutorHome, TutorHomeTutorial } from '@/types/tutor'
import TutorHomeView from '../TutorHomeView.vue'

vi.mock('@/api/tutor', () => ({ getTutorHome: vi.fn<typeof getTutorHome>() }))

const tutorial = (id: string, status: TutorHomeTutorial['status']): TutorHomeTutorial => ({
  id, order: 1, title: `수업 ${id}`, description: '소개', concepts: [{ id: 'c', name: '개념' }], estimatedMinutes: 10, status,
})

/** #165 예시: 01만 완료한 회원 */
const home: TutorHome = {
  areas: [
    { area: 'BASIC', tutorials: [tutorial('tutorial-01', 'COMPLETED')] },
    { area: 'ORDER', tutorials: [] },
    { area: 'SETTLEMENT', tutorials: [tutorial('tutorial-03', 'INCOMPLETE')] },
    { area: 'PORTFOLIO', tutorials: [tutorial('tutorial-02', 'INCOMPLETE')] },
    { area: 'CHART', tutorials: [] },
  ],
}

const empty = { template: '<div />' }

function makeRouter(): Router {
  return createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/tutor', name: 'tutor-home', component: TutorHomeView },
      { path: '/tutor/tutorials/:tutorialId', name: 'tutor-tutorial', component: empty },
      { path: '/tutor/report', name: 'tutor-report', component: empty },
      { path: '/auth/login', name: 'login', component: empty },
    ],
  })
}

async function mountHome(path = '/tutor') {
  const router = makeRouter()
  await router.push(path)
  const view = mount(TutorHomeView, { global: { plugins: [router] } })
  await flushPromises()
  return { view, router }
}

const shown = (view: Awaited<ReturnType<typeof mountHome>>['view']) =>
  view.findAll('[data-tutorial]').filter((item) => item.isVisible()).map((item) => item.attributes('data-tutorial'))

beforeEach(() => {
  vi.resetAllMocks()
  vi.mocked(getTutorHome).mockResolvedValue(home)
})

describe('튜터 홈', () => {
  it('영역 순서대로 목록과 상태를 보여 주고 추천·레벨은 없다', async () => {
    const { view } = await mountHome()
    expect(view.findAll('[data-area]').map((area) => area.attributes('data-area'))).toEqual(['BASIC', 'ORDER', 'SETTLEMENT', 'PORTFOLIO', 'CHART'])
    expect(shown(view)).toEqual(['tutorial-01', 'tutorial-03', 'tutorial-02'])
    expect(view.get('[data-tutorial="tutorial-01"]').text()).toContain('완료')
    expect(view.text()).not.toMatch(/추천|레벨/)
  })

  it('필터는 받은 목록만 거르고 주소에 남으며 다시 요청하지 않는다', async () => {
    const { view, router } = await mountHome()
    await view.get('[data-filter="COMPLETED"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query.status).toBe('COMPLETED')
    expect(shown(view)).toEqual(['tutorial-01'])

    await view.get('[data-filter="INCOMPLETE"]').trigger('click')
    await flushPromises()
    expect(shown(view)).toEqual(['tutorial-03', 'tutorial-02'])

    await view.get('[data-filter="ALL"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.query.status).toBeUndefined()
    expect(shown(view)).toHaveLength(3)
    expect(getTutorHome).toHaveBeenCalledTimes(1)
  })

  it('거른 결과가 없으면 빈 상태 안내를 보여 준다', async () => {
    vi.mocked(getTutorHome).mockResolvedValue({ areas: home.areas.map((area) => ({ ...area, tutorials: area.tutorials.filter((item) => item.status === 'INCOMPLETE') })) })
    const { view } = await mountHome('/tutor?status=COMPLETED')
    expect(view.get('[data-test="empty"]').text()).toBe('아직 완료한 튜토리얼이 없어요.')
    expect(view.find('[data-test="selected"]').exists()).toBe(false)
  })

  it('처음에는 맨 위 튜토리얼을, 고르면 그 튜토리얼의 설명을 보여 준다', async () => {
    const { view } = await mountHome()
    expect(view.get('[data-test="selected"]').text()).toContain('수업 tutorial-01')
    expect(view.get('[data-test="start"]').text()).toBe('다시 하기')

    await view.get('[data-tutorial="tutorial-03"] button').trigger('click')
    expect(view.get('[data-tutorial="tutorial-03"] button').attributes('aria-pressed')).toBe('true')
    expect(view.get('[data-test="selected"]').text()).toContain('수업 tutorial-03')
    expect(view.get('[data-test="start"]').text()).toBe('튜토리얼 시작')

    // 고른 항목이 필터로 사라지면 남은 목록의 맨 위 항목을 보여 준다.
    await view.get('[data-filter="COMPLETED"]').trigger('click')
    await flushPromises()
    expect(view.get('[data-test="selected"]').text()).toContain('수업 tutorial-01')
  })

  it('필터마다 튜토리얼 개수를 보여 준다', async () => {
    const { view } = await mountHome()
    expect(view.findAll('[data-filter]').map((button) => button.text())).toEqual(['전체 3', '미완료 2', '완료 1'])
  })

  it('고른 튜토리얼과 리포트로 이동한다', async () => {
    const { view, router } = await mountHome()
    await view.get('[data-tutorial="tutorial-03"] button').trigger('click')
    await view.get('[data-test="start"]').trigger('click')
    await flushPromises()
    expect(router.currentRoute.value.params.tutorialId).toBe('tutorial-03')

    const again = await mountHome()
    await again.view.get('[data-test="report-link"]').trigger('click')
    await flushPromises()
    expect(again.router.currentRoute.value.name).toBe('tutor-report')
  })

  it('조회에 실패하면 완료 여부 없이 오류를 알린다', async () => {
    vi.mocked(getTutorHome).mockRejectedValue(new ApiError('INTERNAL_ERROR', '오류', 500))
    const { view } = await mountHome()
    expect(view.get('[data-test="home-error"]').text()).toContain('불러오지 못했어요')
    expect(view.find('[data-tutorial]').exists()).toBe(false)
  })

  it('세션이 없으면 로그인으로 보낸다', async () => {
    vi.mocked(getTutorHome).mockRejectedValue(new ApiError('AUTH_REQUIRED', '로그인', 401))
    const { router } = await mountHome()
    expect(router.currentRoute.value.name).toBe('login')
    expect(router.currentRoute.value.query.next).toBe('tutor-home')
  })
})
