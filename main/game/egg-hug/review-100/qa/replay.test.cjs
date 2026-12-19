const test = require('node:test')
const assert = require('node:assert/strict')
const { apply, initial } = require('../engine.js')
const levels = require('../levels.js')
test('hidden boundaries, ice, lock, clearing and simultaneous releases', () => {
  const s = initial({ rows: ['Ppp', 'pp', 'gb', 'b', ''], ice: [2], key: 'p' })
  assert.equal(apply(s, 0, 4), null)
  assert.equal(apply(s, 2, 3), null)
  assert.equal(apply(s, 3, 2), null)
  assert.deepEqual(apply(s, 0, 1), {
    rows: ['p', '', 'gb', 'b', ''],
    ice: [],
    key: null,
  })
  assert.equal(s.rows[0], 'Ppp')
  const a = initial({ rows: ['Bpp', 'ppp', ''], key: 'g' })
  assert.deepEqual(apply(a, 0, 1).rows, ['Bp', '', ''])
  assert.equal(apply(a, 0, 1).key, 'g')
})
test('90 distinct starts, correct counts, legal obstacles and complete solutions', () => {
  assert.equal(levels.length, 90)
  const seen = new Set()
  for (const [i, l] of levels.entries()) {
    const { id, rows, ice, key, solution } = l
    assert.equal(id, i + 11)
    const colors = rows.join('').toLowerCase()
    const count = new Set(colors).size
    assert.equal(count, id < 16 ? 4 : id < 46 ? 5 : id < 76 ? 6 : 7)
    for (const c of new Set(colors)) {
      assert.ok('pbgycov'.includes(c))
      assert.ok([4, 8].includes(colors.split(c).length - 1))
    }
    assert.ok(
      rows.length <= 9 && rows.every((r) => r.length <= 4 && !/[A-Z]$/.test(r)),
    )
    if (key) assert.ok(colors.includes(key) && !rows.at(-1))
    for (const j of ice) assert.match(rows[j], /[a-z]$/)
    const code = JSON.stringify([rows, ice, key])
    assert.ok(!seen.has(code))
    seen.add(code)
    let state = initial(l)
    for (const [a, b] of solution) {
      state = apply(state, a, b)
      assert.ok(state, 'bad step in ' + id)
    }
    assert.equal(state.rows.join(''), '')
    assert.equal(state.key, null)
    assert.equal(state.ice.length, 0)
  }
})

test('chapter gates, duplicate colors and no pre-cleared tray', () => {
  for (const { id, rows, key, ice } of levels) {
    const double = [94, 97, 99].includes(id)
    const lock = (id >= 61 && id <= 75) || (id >= 91 && !double)
    assert.equal(!!key, lock)
    assert.equal(ice.length, id < 76 ? 0 : id >= 86 && id % 2 === 0 ? 2 : 1)
    assert.equal(new Set(ice).size, ice.length)
    assert.equal(
      rows.filter((x) => !x).length,
      id <= 30 || (id >= 46 && !double) ? 2 : 1,
    )
    const hidden =
      id < 46
        ? 0
        : id <= 60
          ? 1 + Math.floor((id - 46) / 3)
          : id <= 75
            ? id <= 65
              ? 0
              : 2
            : id <= 90
              ? id <= 80
                ? 0
                : 3
              : id - 88
    assert.equal((rows.join('').match(/[A-Z]/g) || []).length, hidden)
    assert.ok(
      rows.every(
        (row) =>
          !row || (row.length === 4 && new Set(row.toLowerCase()).size > 1),
      ),
    )
    const colors = rows.join('').toLowerCase()
    assert.equal(colors.length / 4 - new Set(colors).size, double ? 1 : 0)
  }
})

test('tutorial and finale checkpoints follow the supplied paths',()=>{
  function at(id,step){
    const l=levels[id-11]
    return l.solution.slice(0,step).reduce((s,m)=>apply(s,...m),initial(l))
  }
  assert.equal(at(46,1).rows[0],'pbo')
  assert.equal(at(61,4).key,'g')
  assert.equal(at(61,5).key,null)
  assert.deepEqual(at(76,1).ice,[5])
  assert.deepEqual(at(76,2).ice,[])
  assert.equal(at(100,5).ice.length,2)
  assert.equal(at(100,6).ice.length,0)
  assert.equal(at(100,14).key,'c')
  assert.equal(at(100,15).key,null)
  assert.equal(at(100,25).rows.join(''),'')
})
