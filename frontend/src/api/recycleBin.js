import request from './request'

export const recycleBinApi = {
  list: (params) => request.get('/recycle-bin/list', { params }),
  revert: (tids, accountId, fileNames, filePaths) => request.post('/recycle-bin/revert', { tids, accountId, fileNames, filePaths }),
  delete: (tids, accountId, fileNames, filePaths) => request.post('/recycle-bin/delete', { tids: tids || [], accountId, fileNames, filePaths }),
}
