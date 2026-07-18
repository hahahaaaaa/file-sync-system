import request from './request'

export const embyToolsApi = {
  listUsers: (params) => request.get('/emby/users', { params }),
  listLibraries: (params) => request.get('/emby/libraries', { params })
}

