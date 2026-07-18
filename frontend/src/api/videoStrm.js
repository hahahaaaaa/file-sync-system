import request from './request'

export const videoStrmApi = {
  listTasks: () => request.get('/video-strm/tasks'),
  createTask: (data) => request.post('/video-strm/tasks', data),
  updateTask: (id, data) => request.put(`/video-strm/tasks/${id}`, data),
  deleteTask: (id) => request.delete(`/video-strm/tasks/${id}`),
  runTask: (id, params) => request.post(`/video-strm/tasks/${id}/run`, null, { params }),
  runTaskAsync: (id, params) => request.post(`/video-strm/tasks/${id}/run-async`, null, { params }),
  runProbeAsync: (id, data) => request.post(`/video-strm/tasks/${id}/probe-run`, data || null),
  pauseTask: (id) => request.post(`/video-strm/tasks/${id}/pause`),
  resumeTask: (id) => request.post(`/video-strm/tasks/${id}/resume`),
  getProgress: (id) => request.get(`/video-strm/tasks/${id}/progress`),
  getProbeProgress: (id) => request.get(`/video-strm/tasks/${id}/probe-progress`),
  getAllRunningProgress: () => request.get('/video-strm/progress/running'),
  getAllRunningProbeProgress: () => request.get('/video-strm/probe-progress/running'),
  listMappings: (params) => request.get('/video-strm/mappings', { params }),
  regenerateMapping: (id, params) => request.post(`/video-strm/mappings/${id}/regenerate`, null, { params }),
  deleteMapping: (id) => request.delete(`/video-strm/mappings/${id}`),
  deleteStrm: (id) => request.post(`/video-strm/mappings/${id}/delete-strm`),
  testEmby: (data) => request.post('/video-strm/emby/test', data),
  refreshEmby: (params) => request.post('/video-strm/emby/refresh', null, { params }),
  getWebhookUrl: (taskId) => request.get('/webhook/url', taskId != null ? { params: { taskId } } : undefined)
}
