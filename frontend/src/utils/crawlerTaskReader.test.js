import test from 'node:test'
import assert from 'node:assert/strict'
import { createCrawlerTaskReader } from './crawlerTaskReader.js'

test('旧版取消和真正失败分别分页，重复处理实时消息不改变接口版本', async () => {
  const reader = createCrawlerTaskReader(async ({ page, status }) => {
    assert.equal(status, 'FAILED')
    const content = ['failed', 'cancelled'].map((phase, i) => ({ id: page * 2 + i, phase, status }))
    return { success: true, data: { content, totalPages: 2 } }
  })
  const task = reader.normalize({ status: 'FAILED', phase: 'cancelled', errorMessage: '任务已取消' })
  assert.equal(reader.normalize(task).status, 'CANCELLED')
  assert.equal(task.errorMessage, null)
  for (const status of ['FAILED', 'CANCELLED']) {
    const { data } = await reader.list({ status, page: 1, size: 1 })
    assert.equal(data.totalElements, 2)
    assert.equal(data.content[0].id, status === 'FAILED' ? 2 : 3)
  }
})

test('新版沿用服务端分页，已暂停优先于进行中的阶段', async () => {
  const reader = createCrawlerTaskReader(async params => ({ success: true, params }))
  const query = { page: 2, size: 10, status: 'CANCELLED' }
  assert.deepEqual((await reader.list(query)).params, query)
  assert.equal(reader.normalize({ status: 'PAUSED', phase: 'prune' }).phase, 'paused')
  assert.equal(reader.normalize({ status: 'FAILED', phase: 'failed' }).status, 'FAILED')
})
