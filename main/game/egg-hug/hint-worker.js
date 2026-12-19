'use strict'
// HTTP 环境下的提示/死局搜索 Worker，避免长时间推演占用主线程。
importScripts('levels.data.js', 'engine.js')

self.onmessage = function (event) {
  const { id, requestId, state, maxStates, maxMs } = event.data || {}
  const level = EggEngine.levels.find((item) => item.id === id)
  let result = { status: 'unknown', path: null }
  if (level) {
    try {
      result = EggEngine.searchHint(level, state, { maxStates, maxMs })
    } catch {
      result = { status: 'unknown', path: null }
    }
  }
  self.postMessage({
    id,
    requestId,
    key: EggEngine.orderedKey(state),
    status: result.status,
    path: result.path,
  })
}
