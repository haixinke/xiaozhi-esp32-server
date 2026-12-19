'use strict'
// 旧十关兼容层：核心移动与求解全部委托给 engine.js，保证只有一份规则实现。
;(function (root, factory) {
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = factory(require('./engine.js'))
  } else {
    root.EggRules = factory(root.EggEngine)
  }
})(typeof globalThis !== 'undefined' ? globalThis : this, function (engine) {
  const levels = engine.levels.slice(0, 10).map((l) => [...l.rows])

  // 旧接口：返回 { board, count, clear }，用于前十关兼容测试。
  function move(board, from, to) {
    const result = engine.apply(
      { rows: board, ice: [], key: null },
      from,
      to,
    )
    if (!result) return null
    return {
      board: result.state.rows,
      count: result.count,
      clear: result.clear,
    }
  }

  // 普通托可互换的广度优先求解，仅用于前十关及不可能局面测试。
  function solve(start) {
    const key = (rows) => [...rows].sort().join('|')
    const seen = new Set([key(start)])
    const queue = [{ board: start, path: [] }]
    for (let head = 0; head < queue.length; head++) {
      const { board, path } = queue[head]
      if (!board.some(Boolean)) return path
      for (let i = 0; i < board.length; i++) {
        for (let j = 0; j < board.length; j++) {
          const result = move(board, i, j)
          if (!result) continue
          const id = key(result.board)
          if (seen.has(id)) continue
          seen.add(id)
          queue.push({ board: result.board, path: [...path, [i, j]] })
        }
      }
    }
    return null
  }

  return { levels, move, solve }
})
