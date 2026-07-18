import request from './request'

export const schedulerApi = {
  status: () => request.get('/scheduler/status')
}

