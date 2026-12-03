import { describe, it, expect, vi, beforeEach } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import HomeView from '../HomeView.vue'
import { getHealth } from '@/api/health'

vi.mock('@/api/health', () => ({ getHealth: vi.fn<() => Promise<{ status: string }>>() }))

describe('HomeView', () => {
  beforeEach(() => {
    vi.mocked(getHealth).mockReset()
  })

  it('shows server status when health succeeds', async () => {
    vi.mocked(getHealth).mockResolvedValue({ status: 'UP' })
    const wrapper = mount(HomeView)
    expect(wrapper.text()).toContain('확인 중...')
    await flushPromises()
    expect(wrapper.text()).toContain('서버 상태: UP')
  })

  it('shows connection failure when backend is down', async () => {
    vi.mocked(getHealth).mockRejectedValue(new Error('Network Error'))
    const wrapper = mount(HomeView)
    await flushPromises()
    expect(wrapper.text()).toContain('서버 연결 실패')
  })
})
