'use strict'
// 蛋宝宝排排坐纯规则引擎：不依赖 DOM，浏览器与 Node 测试共用同一份移动/求解逻辑。
;(function (root, factory) {
  if (typeof module !== 'undefined' && module.exports) {
    const data =
      typeof LEVEL_DATA !== 'undefined' ? LEVEL_DATA : require('./levels.data.js')
    module.exports = factory(data)
  } else {
    root.EggEngine = factory(root.LEVEL_DATA)
  }
})(typeof globalThis !== 'undefined' ? globalThis : this, function (LEVEL_DATA) {
  const levels = LEVEL_DATA.map((l) => ({
    id: l.id,
    rows: [...l.rows],
    ice: [...(l.ice || [])],
    key: l.key ?? null,
    solution: (l.solution || []).map((m) => [...m]),
  }))

  // 生成开局状态，复制行数组避免共享关卡模板。
  function initial(level) {
    return {
      rows: [...level.rows],
      ice: [...(level.ice || [])],
      key: level.key ?? null,
    }
  }

  function solved(state) {
    return state.rows.every((r) => r === '')
  }

  function countEggs(state) {
    return state.rows.reduce((n, r) => n + r.length, 0)
  }

  // 一次合法移动：返回下一状态及动画所需事件，非法时返回 null。
  function apply(state, from, to) {
    const rows = state.rows
    const source = rows[from]
    const target = rows[to]
    if (from === to || !source || target == null || target.length >= 4)
      return null
    if (state.ice.includes(from) || state.ice.includes(to)) return null
    const last = rows.length - 1
    if (state.key && (from === last || to === last)) return null
    const color = source.at(-1)
    // 最右一颗必须是已揭晓的小写蛋；大写蛋只作为隐藏边界，不可移动。
    if (!color || color < 'a' || color > 'z') return null
    if (target && target.at(-1) !== color) return null
    let count = 1
    while (
      target.length + count < 4 &&
      source.at(-1 - count) === color
    )
      count++
    const rawLeft = source.slice(0, -count)
    const revealMatch = /[A-Z]$/.test(rawLeft)
    const left = revealMatch
      ? rawLeft.slice(0, -1) + rawLeft.at(-1).toLowerCase()
      : rawLeft
    const right = target + color.repeat(count)
    const clear = right === color.repeat(4)
    const unlocked = clear && state.key === color
    const thawed = clear && state.ice.length > 0
    const nextRows = rows.map((r, i) =>
      i === from ? left : i === to ? (clear ? '' : right) : r,
    )
    return {
      state: {
        rows: nextRows,
        key: unlocked ? null : state.key,
        ice: clear ? [] : state.ice,
      },
      count,
      color,
      clear,
      revealed: revealMatch ? rawLeft.at(-1).toLowerCase() : null,
      unlocked,
      thawed,
    }
  }

  // 兼容旧接口名称。
  const move = apply

  // 枚举当前所有合法移动，按源/目标原始索引返回。
  function legalMoves(state) {
    const out = []
    for (let i = 0; i < state.rows.length; i++) {
      for (let j = 0; j < state.rows.length; j++) {
        const result = apply(state, i, j)
        if (result) out.push([i, j, result])
      }
    }
    return out
  }

  // 完整有序状态键：用于缓存与异步版本校验，保留托顺序、大小写、冰与锁。
  function orderedKey(state) {
    return (
      state.rows.join('|') +
      '#' +
      [...state.ice].sort((a, b) => a - b).join(',') +
      '#' +
      (state.key || '')
    )
  }

  // 规范化键：普通空托等价，但冰托、锁托与隐藏大小写保持独立属性后排序。
  function canonicalKey(state) {
    const last = state.rows.length - 1
    const parts = state.rows.map(
      (row, i) =>
        row +
        (state.ice.includes(i) ? '*' : '') +
        (state.key && i === last ? '!' : ''),
    )
    parts.sort()
    return (state.key || '-') + '#' + parts.join('|')
  }

  // 逐关构建参考解路径表：完整有序状态 → 下一步。只保留最近关卡，避免缓存无限增长。
  const indexCache = new Map()
  function buildSolutionIndex(level) {
    const cached = indexCache.get(level.id)
    if (cached) return cached
    if (indexCache.size >= 2) indexCache.clear()
    const map = new Map()
    let state = initial(level)
    const steps = level.solution || []
    for (let i = 0; i < steps.length; i++) {
      const key = orderedKey(state)
      // 同一状态多次出现时保留离通关更近的后续步骤。
      const existing = map.get(key)
      if (!existing || existing.length > steps.length - i)
        map.set(key, steps.slice(i))
      const [from, to] = steps[i]
      const result = apply(state, from, to)
      if (!result) break
      state = result.state
    }
    if (!map.has(orderedKey(state))) map.set(orderedKey(state), [])
    indexCache.set(level.id, map)
    return map
  }

  // 换关时释放参考解缓存，避免长期占用内存。
  function clearIndexCache() {
    indexCache.clear()
  }

  function scoreState(state, depth) {
    const rows = state.rows
    let eggs = 0
    let runs = 0
    let spread = 0
    const places = new Map()
    for (let i = 0; i < rows.length; i++) {
      const lower = rows[i].toLowerCase()
      eggs += lower.length
      let prev = ''
      for (const ch of lower) {
        if (ch !== prev) {
          runs++
          let set = places.get(ch)
          if (!set) places.set(ch, (set = new Set()))
          set.add(i)
          prev = ch
        }
      }
    }
    for (const set of places.values()) spread += set.size - 1
    return (
      eggs * 10 +
      runs * 2 +
      spread * 2 +
      state.ice.length * 3 +
      (state.key ? 40 : 0) +
      depth * 0.5
    )
  }

  // 简单二叉最小堆，按 f 值取最优节点。
  class Heap {
    constructor() {
      this.a = []
      this.seq = 0
    }
    get size() {
      return this.a.length
    }
    less(x, y) {
      return x.f < y.f || (x.f === y.f && x.seq < y.seq)
    }
    push(node) {
      node.seq = this.seq++
      const a = this.a
      a.push(node)
      let i = a.length - 1
      while (i > 0) {
        const p = (i - 1) >> 1
        if (!this.less(a[i], a[p])) break
        ;[a[i], a[p]] = [a[p], a[i]]
        i = p
      }
    }
    pop() {
      const a = this.a
      if (!a.length) return undefined
      const top = a[0]
      const last = a.pop()
      if (a.length) {
        a[0] = last
        let i = 0
        for (;;) {
          const l = i * 2 + 1
          const r = l + 1
          let m = i
          if (l < a.length && this.less(a[l], a[m])) m = l
          if (r < a.length && this.less(a[r], a[m])) m = r
          if (m === i) break
          ;[a[i], a[m]] = [a[m], a[i]]
          i = m
        }
      }
      return top
    }
  }

  // 生成器式有界提示搜索。浏览器按时间片驱动，Node 可直接跑完。
  // 返回 {status:'solved'|'dead'|'unknown', path}。
  function* hintSearch(level, startState, options = {}) {
    const maxStates = options.maxStates ?? 40000
    const maxMs = options.maxMs ?? 800
    const now = options.now || (() => Date.now())
    const began = now()
    const cache = buildSolutionIndex(level)
    const startKey = orderedKey(startState)
    if (cache.has(startKey)) {
      const path = cache.get(startKey)
      if (path.length === 0) return { status: 'solved', path: [] }
      const [from, to] = path[0]
      if (apply(startState, from, to))
        return { status: 'solved', path: path.map((m) => [...m]) }
    }
    if (solved(startState)) return { status: 'solved', path: [] }
    const roots = legalMoves(startState)
    if (!roots.length) return { status: 'dead', path: null }

    const heap = new Heap()
    const seen = new Set([canonicalKey(startState)])
    const root = { state: startState, parent: null, move: null, depth: 0, f: 0 }
    heap.push(root)
    let expanded = 0

    while (heap.size) {
      if (expanded >= maxStates || now() - began >= maxMs) {
        return { status: 'unknown', path: null }
      }
      if ((expanded & 7) === 0) yield
      const node = heap.pop()
      expanded++
      const moves = legalMoves(node.state)
      // 优先尝试清除、解锁、解冰与揭谜的动作。
      moves.sort((a, b) => {
        const pa =
          (a[2].clear ? 4 : 0) +
          (a[2].unlocked ? 2 : 0) +
          (a[2].thawed ? 1 : 0) +
          (a[2].revealed ? 1 : 0)
        const pb =
          (b[2].clear ? 4 : 0) +
          (b[2].unlocked ? 2 : 0) +
          (b[2].thawed ? 1 : 0) +
          (b[2].revealed ? 1 : 0)
        return pb - pa
      })
      for (const [from, to, result] of moves) {
        const next = result.state
        const canon = canonicalKey(next)
        if (seen.has(canon)) continue
        seen.add(canon)
        const child = {
          state: next,
          parent: node,
          move: [from, to],
          depth: node.depth + 1,
        }
        // 推演到参考解路径上的局面时直接接回缓存解，避免继续展开。
        const joined = cache.get(orderedKey(next))
        if (joined) {
          const path = [child.move]
          let cur = node
          const prefix = []
          while (cur.parent) {
            prefix.push(cur.move)
            cur = cur.parent
          }
          prefix.reverse()
          path.unshift(...prefix)
          return {
            status: 'solved',
            path: [...path.map((m) => [...m]), ...joined.map((m) => [...m])],
          }
        }
        if (solved(next)) {
          const path = []
          let cur = child
          while (cur.parent) {
            path.push(cur.move)
            cur = cur.parent
          }
          path.reverse()
          return { status: 'solved', path }
        }
        child.f = scoreState(next, child.depth)
        heap.push(child)
      }
    }
    return { status: 'dead', path: null }
  }

  // 同步跑完有界搜索，主要供 Node 测试与简单场景使用。
  function searchHint(level, state, options = {}) {
    const gen = hintSearch(level, state, options)
    let step = gen.next()
    while (!step.done) step = gen.next()
    return step.value
  }

  // 取某托末尾连续同色小写蛋的数量（选中高亮与容量判断共用）。
  function topRun(state, from) {
    const row = state.rows[from]
    const color = row.at(-1)
    if (!color || color < 'a' || color > 'z' || state.ice.includes(from))
      return 0
    if (state.key && from === state.rows.length - 1) return 0
    let n = 1
    while (row.at(-1 - n) === color) n++
    return n
  }

  return {
    levels,
    initial,
    apply,
    move,
    legalMoves,
    solved,
    countEggs,
    orderedKey,
    canonicalKey,
    buildSolutionIndex,
    clearIndexCache,
    hintSearch,
    searchHint,
    topRun,
  }
})
