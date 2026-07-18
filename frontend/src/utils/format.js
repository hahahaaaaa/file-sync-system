import dayjs from 'dayjs'

/**
 * 格式化文件大小
 * @param {number} bytes - 字节数
 * @param {number} decimals - 小数位数
 * @returns {string} 格式化后的大小字符串
 */
export function formatSize(bytes, decimals = 2) {
  if (bytes === null || bytes === undefined || bytes === 0) return '-'
  const k = 1024
  const sizes = ['B', 'KB', 'MB', 'GB', 'TB', 'PB']
  const i = Math.floor(Math.log(bytes) / Math.log(k))
  return parseFloat((bytes / Math.pow(k, i)).toFixed(decimals)) + ' ' + sizes[i]
}

/**
 * 格式化日期时间
 * @param {number|string|Date} timestamp - 时间戳
 * @param {string} format - 格式字符串
 * @returns {string} 格式化后的日期字符串
 */
export function formatDate(timestamp, format = 'YYYY-MM-DD HH:mm:ss') {
  if (!timestamp) return '-'
  return dayjs(timestamp).format(format)
}

/**
 * 格式化相对时间
 * @param {number|string|Date} timestamp - 时间戳
 * @returns {string} 相对时间字符串
 */
export function formatRelativeTime(timestamp) {
  if (!timestamp) return '-'
  const now = dayjs()
  const target = dayjs(timestamp)
  const diffMinutes = now.diff(target, 'minute')

  if (diffMinutes < 1) return '刚刚'
  if (diffMinutes < 60) return `${diffMinutes} 分钟前`
  if (diffMinutes < 1440) return `${Math.floor(diffMinutes / 60)} 小时前`
  if (diffMinutes < 10080) return `${Math.floor(diffMinutes / 1440)} 天前`
  return target.format('YYYY-MM-DD')
}

/**
 * 格式化字节数（等同于 formatSize）
 * @param {number} bytes - 字节数
 * @param {number} decimals - 小数位数
 * @returns {string} 格式化后的大小字符串
 */
export function formatBytes(bytes, decimals = 2) {
  return formatSize(bytes, decimals)
}
