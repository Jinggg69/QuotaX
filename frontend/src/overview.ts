import type { UsageRecord } from './billing'

export interface Overview {
  today: string
  callsToday: number
  pending: number
  spending: { bookDay: string; appId: string; chargedPoints: string }[]
  recent: UsageRecord[]
}

// 按服务端上海日期补齐无扣费日，排名以全部应用的区间实扣为分母。
export function summarizeSpending(report: Overview, range: number) {
  const daily = new Map<string, bigint>()
  const byApp = new Map<string, bigint>()
  const end = Date.parse(report.today)
  let total = 0n
  for (let i = range - 1; i >= 0; i--) {
    daily.set(new Date(end - i * 86400000).toISOString().slice(0, 10), 0n)
  }
  for (const { bookDay, appId, chargedPoints } of report.spending) {
    const dayTotal = daily.get(bookDay)
    if (dayTotal === undefined) continue
    const points = BigInt(chargedPoints)
    daily.set(bookDay, dayTotal + points)
    byApp.set(appId, (byApp.get(appId) ?? 0n) + points)
    total += points
  }
  const ranking = Array.from(byApp, ([id, points]) => ({
    id, points, percent: total ? Number((points * 1000n + total / 2n) / total) / 10 : 0,
  })).sort((a, b) => a.points === b.points ? a.id.localeCompare(b.id) : a.points > b.points ? -1 : 1)
  const days = Array.from(daily, ([date, points]) => ({ date, points }))
  return { total, days, today: daily.get(report.today) ?? 0n, ranking: ranking.slice(0, 5) }
}
