import request from './request'

/**
 * API 模块生成器
 * 为标准 CRUD 端点生成 API 对象，减少样板代码。
 *
 * @param {string} baseUrl - API 基础路径（不含前导斜杠，如 'rename-rules'）
 * @param {object} options
 * @param {object} options.customEndpoints - 追加到生成模块上的自定义方法
 * @returns {object} 包含 list / getById / create / update / delete 及自定义方法的 API 对象
 *
 * @example
 * // 简单场景
 * export const renameRuleApi = createApiModule('rename-rules', {
 *   customEndpoints: {
 *     search: (keyword) => request.get('/rename-rules/search', { params: { keyword } })
 *   }
 * })
 *
 * @example
 * // 带自定义端点的复杂场景
 * export const historyApi = createApiModule('history', {
 *   customEndpoints: {
 *     getUnified: (params) => request.get('/history/unified', { params }),
 *     exportCsv: (params) => request.get('/history/export', { params, responseType: 'blob' })
 *   }
 * })
 */
export function createApiModule(baseUrl, options = {}) {
  const { customEndpoints = {} } = options

  const api = {
    list(params) {
      return request.get(`/${baseUrl}`, { params })
    },

    getById(id) {
      return request.get(`/${baseUrl}/${id}`)
    },

    create(data) {
      return request.post(`/${baseUrl}`, data)
    },

    update(id, data) {
      return request.put(`/${baseUrl}/${id}`, data)
    },

    delete(id) {
      return request.delete(`/${baseUrl}/${id}`)
    }
  }

  return { ...api, ...customEndpoints }
}
