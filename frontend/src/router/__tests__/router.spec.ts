import { describe, it, expect } from 'vitest'
import router from '../index'

describe('router', () => {
  it.each([
    ['/', 'home'],
    ['/trade', 'trade'],
    ['/portfolio', 'portfolio'],
    ['/account', 'account'],
  ])('%s 경로는 %s 라우트로 이동한다', async (path, name) => {
    await router.push(path)
    expect(router.currentRoute.value.name).toBe(name)
  })
})
