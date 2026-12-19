const test = require('node:test')
const assert = require('node:assert/strict')
const { clearStreak } = require('./sound.js')

test('count only consecutive clears, including the current clear', () => {
  const a = ['pppp', 'bbgg', 'ggbb', '']
  const b = ['', 'bbgg', 'ggbb', '']
  const c = ['', 'bbgg', 'gg', 'bb']
  const d = ['', 'bb', '', 'bb']
  assert.equal(clearStreak([], a), 1)
  assert.equal(clearStreak([a], b), 2)
  assert.equal(clearStreak([a, b], c), 1)
  assert.equal(clearStreak([a, b, c], d), 2)
  assert.equal(clearStreak([a], b), 2)
})
