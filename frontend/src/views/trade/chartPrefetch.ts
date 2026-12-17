type Flow = { at: number; consumed: number; supplied: number }

export function createEdgeMonitor() {
  let history: Flow[] = []
  return (at: number, consumed: number, supplied: number, remaining: number, screen: number, samples: number[]) => {
    history = history.filter(entry => at - entry.at < 2000)
    if (consumed > 0 || supplied > 0) history.push({ at, consumed, supplied })
    // Both rates use bars/ms. Count expansion at each edge independently.
    let demand = 0
    let supply = 0
    for (const entry of history) {
      if (at - entry.at < 250) demand += entry.consumed / 250
      supply += entry.supplied / 2000
    }
    const ordered = [...samples].sort((a, b) => a - b)
    const p95 = ordered[Math.ceil(ordered.length * .95) - 1]
    const runwayMs = demand > supply ? Math.max(0, remaining) / (demand - supply) : Infinity
    const distance = samples.length < 3 ? screen * 2 : Math.max(screen, demand * p95! + screen / 2)
    const urgent = samples.length < 3 ? remaining <= screen * 2
      : runwayMs <= p95! + 1000 / 60 || distance > screen * 4
    return { urgent, runwayMs, lead: Math.min(screen * 4, distance),
      forecast: Math.min(screen * 4, demand * (p95 ?? 100)) }
  }
}
