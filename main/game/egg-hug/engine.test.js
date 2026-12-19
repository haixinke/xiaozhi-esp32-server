const test = require('node:test')
const assert = require('node:assert/strict')
const engine = require('./engine.js')

test('100 levels replay their stored solutions to empty and unlock everything', () => {
  assert.equal(engine.levels.length, 100)
  let total = 0
  for (const level of engine.levels) {
    let state = engine.initial(level)
    for (const [from, to] of level.solution) {
      const result = engine.apply(state, from, to)
      assert.ok(result, 'invalid step in level ' + level.id)
      total++
      state = result.state
    }
    assert.ok(engine.solved(state))
    assert.equal(state.key, null)
    assert.deepEqual(state.ice, [])
    assert.ok(engine.solved(engine.initial(level)) === false)
  }
  assert.equal(total, 2048)
})

test('hidden uppercase eggs are strict boundaries and reveal only one layer', () => {
  const s = engine.initial({ rows: ['Pp', 'p', 'ppp', ''], ice: [], key: null })
  // Uppercase at the end cannot be moved.
  assert.equal(engine.apply(engine.initial({ rows: ['pP', ''], ice: [], key: null }), 0, 1), null)
  const r = engine.apply(s, 0, 1)
  assert.ok(r)
  assert.equal(r.revealed, 'p')
  assert.equal(r.count, 1)
  assert.deepEqual(r.state.rows, ['p', 'pp', 'ppp', ''])
  // Moving the top run stops at the uppercase boundary; only one hidden egg reveals.
  const mixed = engine.initial({ rows: ['Ppp', 'p', '', ''], ice: [], key: null })
  const one = engine.apply(mixed, 0, 1)
  assert.equal(one.count, 2)
  assert.equal(one.revealed, 'p')
  assert.equal(one.state.rows[0], 'p')
  assert.equal(one.state.rows[1], 'ppp')
  // Revealed egg becomes lowercase and joins the source suffix for the next move.
  const next = engine.apply(one.state, 0, 1)
  assert.equal(next.count, 1)
  assert.equal(next.clear, true)
  assert.deepEqual(next.state.rows, ['', '', '', ''])
})

test('move count respects target capacity and non-matching target', () => {
  const s = engine.initial({ rows: ['pppp', 'pp', 'b', ''], ice: [], key: null })
  const r = engine.apply(s, 0, 1)
  assert.equal(r.count, 2)
  assert.equal(r.clear, true)
  assert.equal(r.state.rows[0], 'pp')
  assert.equal(r.state.rows[1], '')
  assert.equal(engine.apply(s, 0, 2), null)
  assert.equal(engine.apply(s, 0, 0), null)
  assert.equal(engine.apply(s, 3, 0), null)
})

test('ice blocks both source and target and clears all ice after any clear', () => {
  const s = engine.initial({
    rows: ['pp', 'pp', 'gb', 'b', ''],
    ice: [2, 3],
    key: null,
  })
  assert.equal(engine.apply(s, 2, 4), null)
  assert.equal(engine.apply(s, 4, 2), null)
  assert.equal(engine.apply(s, 3, 2), null)
  const r = engine.apply(s, 0, 1)
  assert.ok(r)
  assert.equal(r.clear, true)
  assert.equal(r.thawed, true)
  assert.deepEqual(r.state.ice, [])
  // A non-clearing move keeps ice as-is.
  const keep = engine.initial({ rows: ['pb', 'b', ''], ice: [0], key: null })
  assert.equal(engine.apply(keep, 0, 2), null)
})

test('lock blocks last tray and unlocks simultaneously with matching clear', () => {
  const s = engine.initial({ rows: ['pp', 'pp', 'g', ''], ice: [], key: 'p' })
  // Locked tray cannot be used as source or target.
  assert.equal(engine.apply(s, 3, 0), null)
  assert.equal(engine.apply(s, 0, 3), null)
  const r = engine.apply(s, 0, 1)
  assert.ok(r)
  assert.equal(r.unlocked, true)
  assert.equal(r.state.key, null)
  // Clearing another color leaves the lock intact.
  const other = engine.initial({ rows: ['gg', 'gg', 'p', ''], ice: [], key: 'p' })
  const r2 = engine.apply(other, 0, 1)
  assert.ok(r2.clear)
  assert.equal(r2.unlocked, false)
  assert.equal(r2.state.key, 'p')
})

test('lock and ice can be released in the same clear', () => {
  // 冻结托 3 与锁托 4 同时在一次绿色消除中解除。
  const ok = engine.initial({ rows: ['gg', 'gg', 'p', 'p', ''], ice: [3], key: 'g' })
  const r = engine.apply(ok, 0, 1)
  assert.ok(r)
  assert.equal(r.unlocked, true)
  assert.equal(r.thawed, true)
  assert.deepEqual(r.state.ice, [])
  assert.equal(r.state.key, null)
})

test('eight-egg double levels make two groups without waiting for eight', () => {
  for (const id of [94, 97, 99]) {
    const level = engine.levels.find((l) => l.id === id)
    assert.equal(level.key, null)
    let state = engine.initial(level)
    let clears = 0
    for (const [from, to] of level.solution) {
      const r = engine.apply(state, from, to)
      assert.ok(r)
      if (r.clear) clears++
      state = r.state
    }
    assert.equal(clears, 8)
  }
})

test('apply never mutates the input state or level template', () => {
  const level = engine.levels[45]
  const before = JSON.stringify(level)
  const state = engine.initial(level)
  const snapshot = JSON.stringify(state)
  engine.apply(state, 0, 6)
  assert.equal(JSON.stringify(state), snapshot)
  assert.equal(JSON.stringify(level), before)
})

test('ordered and canonical keys keep order, hidden case, ice and lock', () => {
  const a = { rows: ['pp', 'Pp', ''], ice: [0], key: null }
  const b = { rows: ['pp', 'pP', ''], ice: [0], key: null }
  const c = { rows: ['Pp', 'pp', ''], ice: [0], key: null }
  assert.notEqual(engine.orderedKey(a), engine.orderedKey(b))
  assert.notEqual(engine.canonicalKey(a), engine.canonicalKey(b))
  assert.notEqual(engine.canonicalKey(a), engine.canonicalKey(c))
  // Two identical plain empty trays collapse in canonical key.
  const d = { rows: ['pp', '', ''], ice: [], key: null }
  const e = { rows: ['pp', '', ''], ice: [], key: null }
  assert.equal(engine.canonicalKey(d), engine.canonicalKey(e))
  // Locked empty tray must not look like a plain empty tray.
  const locked = { rows: ['pp', '', ''], ice: [], key: 'p' }
  assert.notEqual(engine.canonicalKey(d), engine.canonicalKey(locked))
  assert.notEqual(
    engine.canonicalKey({ rows: ['pp', ''], ice: [1], key: null }),
    engine.canonicalKey({ rows: ['pp', ''], ice: [], key: null }),
  )
})

test('solution index answers every state on the stored path', () => {
  for (const level of engine.levels) {
    const index = engine.buildSolutionIndex(level)
    let state = engine.initial(level)
    for (const [from, to] of level.solution) {
      const path = index.get(engine.orderedKey(state))
      assert.ok(path, 'missing index for level ' + level.id)
      assert.deepEqual(path[0], [from, to])
      state = engine.apply(state, from, to).state
    }
    assert.deepEqual(index.get(engine.orderedKey(state)), [])
  }
})

test('hint search solves off-path states, reports dead ends and respects budget', () => {
  // Level 11: make a legal move that is not the first reference move, then ask for a hint.
  const level = engine.levels[10]
  let state = engine.initial(level)
  const first = engine.apply(state, 0, 4)
  state = first.state
  // Undo by reconstructing the initial state and taking another legal move.
  const alt = engine.legalMoves(engine.initial(level)).find(
    ([a, b]) => !(a === 0 && b === 4),
  )
  assert.ok(alt)
  const altState = alt[2].state
  const hint = engine.searchHint(level, altState, { maxStates: 40000, maxMs: 2000 })
  assert.ok(['solved', 'dead'].includes(hint.status))
  if (hint.status === 'solved' && hint.path.length) {
    const [from, to] = hint.path[0]
    assert.ok(engine.apply(altState, from, to))
  }
  // A dead board with no legal moves is reported as dead immediately.
  const dead = { rows: ['p', 'b'], ice: [], key: null }
  assert.equal(engine.searchHint(level, dead).status, 'dead')
  // Budget exhaustion returns unknown, not dead.
  const huge = engine.levels.find((l) => l.id === 100)
  const tiny = engine.searchHint(huge, engine.initial(huge), { maxStates: 5, maxMs: 50 })
  assert.ok(['unknown', 'solved'].includes(tiny.status))
  // Solved state yields empty path.
  assert.deepEqual(engine.searchHint(level, { rows: ['', ''], ice: [], key: null }), {
    status: 'solved',
    path: [],
  })
})

test('topRun respects ice, lock and hidden boundary', () => {
  const s = engine.initial({ rows: ['ppb', 'Ppp', 'pp', ''], ice: [2], key: 'b' })
  assert.equal(engine.topRun(s, 0), 1)
  assert.equal(engine.topRun(s, 1), 2)
  assert.equal(engine.topRun(s, 2), 0)
  assert.equal(engine.topRun(s, 3), 0)
})

test('hint search generator yields and still finishes', () => {
  const level = engine.levels[12]
  const gen = engine.hintSearch(level, engine.initial(level), { maxStates: 40000, maxMs: 2000 })
  let steps = 0
  let result
  for (;;) {
    const step = gen.next()
    steps++
    if (step.done) {
      result = step.value
      break
    }
  }
  assert.equal(result.status, 'solved')
  assert.ok(steps >= 1)
  let s = engine.initial(level)
  for (const [a, b] of result.path) {
    const r = engine.apply(s, a, b)
    assert.ok(r)
    s = r.state
  }
  assert.ok(engine.solved(s))
})
