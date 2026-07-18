import request from './request'

export const templatesApi = {
  // 获取所有模板
  getTemplates() {
    return request.get('/sync/templates')
  },

  // 创建模板
  createTemplate(data) {
    return request.post('/sync/templates', data)
  },

  // 从任务创建模板
  createTemplateFromTask(taskId) {
    return request.post(`/sync/templates/from-task/${taskId}`)
  },

  // 从模板创建任务
  createTaskFromTemplate(templateId, variables = {}) {
    return request.post(`/sync/templates/${templateId}/create-task`, variables)
  },

  // 删除模板
  deleteTemplate(id) {
    return request.delete(`/sync/templates/${id}`)
  }
}
