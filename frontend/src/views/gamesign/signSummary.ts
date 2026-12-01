import type { SignAccountOut } from '@/api'

/** 旧结果把社区名与角色名合在同一字段；仅拆解有明确 UID 的格式。 */
export function signRoleIdentity(value = '') {
  const match = value.match(/^([^/]+)\/([^/]+)\((\d+)\)$/)
  if (!match) return { name: value, uid: '' }
  return { name: match[1] === match[2] ? match[1] : `${match[1]} / ${match[2]}`, uid: match[3] }
}

/** 共享的库洛币签到放在游戏结果之后；旧记录保留合并状态，不猜测分项成功。 */
export function getAccountSignSteps(account: SignAccountOut) {
  return (account.games ?? [])
    .flatMap(game => {
      const details = game.details?.length
        ? game.details
        : [
            {
              kind: 'combined' as const,
              status: game.status,
              reward: game.reward,
              reason: game.reason,
            },
          ]
      return details.map(detail => ({
        ...detail,
        game: game.game,
        account: detail.kind === 'community' ? '' : game.account,
        signedAt: game.signedAt,
      }))
    })
    .sort(
      (first, second) => Number(first.kind === 'community') - Number(second.kind === 'community')
    )
}

/** 中文状态是后端协议，不能翻译后比较。
 *
 * 「跳过」由云原神等平台在「流程已跑完、只是没东西可签」时给出，后端把它算作已完成
 * （`app/tools/community_contract.py` 的 `is_community_sign_completed`），
 * 所以前端也不能把它计入失败，否则概览会显示成什么都没签上。
 */
const SIGN_COMPLETED_STATUSES = new Set(['成功', '已签到', '跳过'])

export function isSignStepCompleted(status?: string) {
  return SIGN_COMPLETED_STATUSES.has(status ?? '')
}

/** 历史结果缺少时间时视为尚未确认，不能推断成今天成功。 */
export function summarizeSignResults(accounts: SignAccountOut[], today: string) {
  let success = 0
  let failed = 0
  let pending = 0
  for (const account of accounts) {
    const steps = getAccountSignSteps(account)
    if (!steps.length) pending++
    for (const step of steps) {
      if (!today || step.signedAt?.slice(0, 10) !== today) {
        pending++
      } else if (isSignStepCompleted(step.status)) {
        success++
      } else {
        failed++
      }
    }
  }
  return { success, failed, pending }
}

export function getSignSummaryState(
  counts: ReturnType<typeof summarizeSignResults>
): 'success' | 'partial' | 'failed' | 'pending' {
  if (counts.failed) return counts.success ? 'partial' : 'failed'
  if (counts.pending || !counts.success) return 'pending'
  return 'success'
}
