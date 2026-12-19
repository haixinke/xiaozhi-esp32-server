'use strict'
const levels = [
  ['ppbb', 'bbgg', 'ggpp', ''],
  ['pbgg', 'gbpp', 'bpgb', ''],
  ['pbgp', 'bgpb', 'gpgb', ''],
  ['ppbg', 'bbgy', 'ggyp', 'yypb', '', ''],
  ['pgyb', 'gbpy', 'bypg', 'ypbg', '', ''],
  ['pgby', 'bygp', 'ypbg', 'gbyp', ''],
  ['ppbg', 'bbgy', 'ggyc', 'yycp', 'ccpb', ''],
  ['pgbc', 'bycg', 'ycgp', 'cpby', 'gpyb', ''],
  ['pycb', 'pbgg', 'ycpg', 'gcbp', 'ybyc', ''],
  ['bbyc', 'gpyb', 'bgcp', 'gcpy', 'gypc', ''],
]

function move(board, from, to) {
  const source = board[from],
    target = board[to]
  const color = source.at(-1)
  if (
    !color ||
    from === to ||
    target.length >= 4 ||
    (target && target.at(-1) !== color)
  )
    return null
  let count = 1
  while (count < 4 - target.length && source.at(-1 - count) === color) count++
  const row = target + color.repeat(count)
  const clear = row === color.repeat(4)
  const next = board.map((r, i) => {
    if (i === from) return source.slice(0, -count)
    if (i === to) return clear ? '' : row
    return r
  })
  return { board: next, count, clear }
}

// Tray positions are interchangeable for reachability.
function solve(start) {
  const key = (rows) => [...rows].sort().join('|')
  const seen = new Set([key(start)])
  const queue = [{ board: start, path: [] }]
  for (const { board, path } of queue) {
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
if (typeof module !== 'undefined') module.exports = { levels, move, solve }
