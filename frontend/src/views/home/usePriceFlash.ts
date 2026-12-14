import { reactive } from 'vue'

export function usePriceFlash() {
  const flashes = reactive(new Map<string, string>())
  const timers = new Map<string, number>()
  function clear(code: string) {
    window.clearTimeout(timers.get(code))
    timers.delete(code)
    flashes.delete(code)
  }
  function flash(code: string, old: number | null, price: number | null) {
    if (old === null || price === null || price === old) return
    clear(code)
    flashes.set(code, price > old ? 'flash-up' : 'flash-down')
    const timer = window.setTimeout(() => {
      if (timers.get(code) === timer) clear(code)
    }, 500)
    timers.set(code, timer)
  }
  function retain(codes: Set<string>) {
    for (const code of timers.keys()) if (!codes.has(code)) clear(code)
  }
  return { flashes, flash, retain }
}
