export const stripWindowsVerbatimPrefix = (path) => {
  if (typeof path !== 'string') return path
  if (path.startsWith('\\\\?\\UNC\\')) {
    return `\\\\${path.slice('\\\\?\\UNC\\'.length)}`
  }
  if (path.startsWith('\\\\?\\')) {
    return path.slice('\\\\?\\'.length)
  }
  return path
}

export const isWindowsPath = (path) => {
  if (typeof path !== 'string') return false
  const normalized = stripWindowsVerbatimPrefix(path).replace(/\//g, '\\')
  return /^[A-Za-z]:\\/.test(normalized) || normalized.startsWith('\\\\')
}
