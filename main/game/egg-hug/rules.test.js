const test = require('node:test')
const assert = require('node:assert/strict')
const { levels, move, solve } = require('./rules.js')

test('moves only matching suffix, blocks invalid targets and clears four', () => {
  const board = Object.freeze(['app', 'pa', 'ppp', ''])
  assert.equal(move(board, 0, 0), null)
  assert.equal(move(board, 3, 0), null)
  assert.equal(move(board, 0, 1), null)
  assert.equal(move(['a', 'pppa'], 0, 1), null)
  assert.deepEqual(move(board, 0, 3).board, ['a', 'pa', 'ppp', 'pp'])
  assert.deepEqual(move(board, 0, 2), {
    board: ['ap', 'pa', '', ''],
    count: 1,
    clear: true,
  })
  assert.equal(solve(['abab', 'baba']), null)
})

test('ten unique balanced levels can all be completed using hints', () => {
  assert.equal(new Set(levels.map(String)).size, 10)
  for (const start of levels) {
    const eggs = start.join('')
    for (const color of new Set(eggs)) assert.equal(eggs.split(color).length, 5)
    let board = start
    for (let n = 0; board.join(''); n++) {
      assert.ok(n < 40)
      const path = solve(board)
      assert.ok(path, String(board))
      if (!n) console.log(start.join(' '), path.length)
      board = move(board, ...path[0]).board
    }
  }
})
