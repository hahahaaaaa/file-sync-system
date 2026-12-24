// 旧版后端把用户取消存在 FAILED + cancelled 中，列表、抽屉和 STOMP 共用同一展示语义。
export function normalizeCrawlerTask(task) {
  if (task?.status === 'FAILED' && task.phase === 'cancelled') {
    return { ...task, status: 'CANCELLED', message: '任务已取消', errorMessage: null }
  }
  if (task?.status === 'PAUSED') return { ...task, phase: 'paused' }
  return task
}

export function createCrawlerTaskReader(listTasks) {
  let legacy

  function normalize(task) {
    const row = normalizeCrawlerTask(task)
    if (task?.status === 'FAILED' && row.status === 'CANCELLED') legacy = true
    return row
  }

  async function list(params) {
    const { status, page, size } = params
    if (status !== 'FAILED' && status !== 'CANCELLED') return listTasks(params)

    // 未读到历史取消记录时只探测一次，避免给旧接口反复传不支持的枚举。
    if (legacy === undefined) {
      const check = await listTasks({ ...params, status: 'CANCELLED', page: 0, size: 1 })
      legacy = !check.success
    }
    if (!legacy) return listTasks(params)

    // 旧接口的失败和取消共用一个结果集，必须先拆分再分页。
    const matches = []
    let result
    let index = 0
    do {
      result = await listTasks({ ...params, status: 'FAILED', page: index++, size: 100 })
      if (!result.success) return result
      const rows = result.data?.content || []
      matches.push(...rows.map(normalize).filter(row => row.status === status))
      if (!rows.length) break
    } while (index < result.data.totalPages)
    const start = page * size
    return { ...result, data: { ...result.data, number: page, size, totalElements: matches.length,
      totalPages: Math.ceil(matches.length / size), content: matches.slice(start, start + size) } }
  }

  return { normalize, list }
}
