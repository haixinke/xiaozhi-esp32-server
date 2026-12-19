const test = require('node:test')
const assert = require('node:assert/strict')
const progress = require('./progress.js')

test('fresh install starts at level 1 with empty cleared set', () => {
  assert.deepEqual(progress.normalize(null, null), {
    version: 2,
    currentId: 1,
    cleared: [],
  })
})

test('legacy zero-based index migrates by adding one without marking earlier levels cleared', () => {
  assert.deepEqual(progress.normalize(null, '0'), {
    version: 2,
    currentId: 1,
    cleared: [],
  })
  assert.deepEqual(progress.normalize(null, '6'), {
    version: 2,
    currentId: 7,
    cleared: [],
  })
  assert.equal(progress.normalize(null, 'abc').currentId, 1)
  assert.equal(progress.normalize(null, '10').currentId, 1)
  assert.equal(progress.normalize(null, '-1').currentId, 1)
  assert.equal(progress.normalize(null, '3.5').currentId, 1)
})

test('v2 progress validates, dedupes and filters out-of-range cleared ids', () => {
  const p = progress.normalize(
    JSON.stringify({ version: 2, currentId: 11, cleared: [3, 1, 3, 0, 101, '2', 100] }),
    '5',
  )
  assert.deepEqual(p, { version: 2, currentId: 11, cleared: [1, 3, 100] })
})

test('invalid v2 data falls back to level 1', () => {
  assert.deepEqual(progress.normalize('{oops', '4'), {
    version: 2,
    currentId: 1,
    cleared: [],
  })
  assert.equal(progress.normalize(JSON.stringify({ version: 1, currentId: 9 }), null).currentId, 1)
  assert.equal(progress.normalize(JSON.stringify({ version: 2, currentId: 999, cleared: [] }), null).currentId, 1)
  assert.equal(progress.normalize(JSON.stringify({ version: 2, currentId: 5, cleared: 'x' }), null).cleared.length, 0)
})

test('serialize round-trips and withCleared does not mutate input', () => {
  const base = { version: 2, currentId: 2, cleared: [1] }
  const next = progress.withCleared(base, 2)
  assert.deepEqual(base.cleared, [1])
  assert.deepEqual(next.cleared, [1, 2])
  assert.equal(progress.isCleared(next, 2), true)
  const again = progress.withCleared(next, 2)
  assert.deepEqual(again.cleared, [1, 2])
  assert.deepEqual(progress.normalize(progress.serialize(next), null), next)
})

test('chapter calculation, all-cleared check and parsing edge cases', () => {
  assert.equal(progress.chapterOf(1), 0)
  assert.equal(progress.chapterOf(20), 0)
  assert.equal(progress.chapterOf(21), 1)
  assert.equal(progress.chapterOf(100), 4)
  assert.equal(progress.allCleared({ cleared: [1, 2] }), false)
  assert.equal(
    progress.allCleared({ cleared: Array.from({ length: 100 }, (_, i) => i + 1) }),
    true,
  )
  // Duplicate entries must not fake 100 cleared levels.
  assert.equal(progress.allCleared({ cleared: Array(100).fill(1) }), false)
  assert.equal(progress.parseLegacy(' 9 '), 10)
  assert.equal(progress.parseLegacy(''), null)
  assert.equal(progress.parseLegacy('+2'), null)
})
