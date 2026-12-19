'use strict'
// 本地进度存取纯函数：负责 v2 存档格式校验、旧版索引迁移与已过关集合去重。
;(function (root, factory) {
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = factory()
  } else {
    root.EggProgress = factory()
  }
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const KEY = 'egg-hug-progress-v2'
  const LEGACY_KEY = 'egg-hug-level-v1'
  const TOTAL = 100

  function validId(value) {
    return Number.isInteger(value) && value >= 1 && value <= TOTAL
  }

  function cleanCleared(value) {
    if (!Array.isArray(value)) return []
    const set = new Set()
    for (const id of value) if (validId(id)) set.add(id)
    return [...set].sort((a, b) => a - b)
  }

  // 解析旧版保存的零基索引字符串；仅接受 0–9 的合法整数。
  function parseLegacy(raw) {
    if (raw == null) return null
    const text = String(raw).trim()
    if (!/^\d+$/.test(text)) return null
    const index = Number(text)
    if (!Number.isInteger(index) || index < 0 || index > 9) return null
    return index + 1
  }

  // rawV2/legacyRaw 为 localStorage 的原始字符串或 null；返回规范进度对象。
  function normalize(rawV2, legacyRaw) {
    if (rawV2 == null) {
      const migrated = parseLegacy(legacyRaw)
      return { version: 2, currentId: migrated ?? 1, cleared: [] }
    }
    let data
    try {
      data = JSON.parse(rawV2)
    } catch {
      return { version: 2, currentId: 1, cleared: [] }
    }
    if (!data || typeof data !== 'object' || data.version !== 2)
      return { version: 2, currentId: 1, cleared: [] }
    return {
      version: 2,
      currentId: validId(data.currentId) ? data.currentId : 1,
      cleared: cleanCleared(data.cleared),
    }
  }

  function serialize(progress) {
    return JSON.stringify({
      version: 2,
      currentId: validId(progress.currentId) ? progress.currentId : 1,
      cleared: cleanCleared(progress.cleared),
    })
  }

  function withCleared(progress, id) {
    if (!validId(id)) return progress
    const cleared = cleanCleared([...progress.cleared, id])
    return { ...progress, cleared }
  }

  function isCleared(progress, id) {
    return progress.cleared.includes(id)
  }

  function chapterOf(id) {
    return Math.floor((id - 1) / 20)
  }

  function allCleared(progress) {
    return cleanCleared(progress.cleared).length === TOTAL
  }

  return {
    KEY,
    LEGACY_KEY,
    TOTAL,
    normalize,
    serialize,
    withCleared,
    isCleared,
    chapterOf,
    allCleared,
    parseLegacy,
  }
})
