'use strict'

// Review-only pure rules. Uppercase letters are concealed, not movable.
function initial({ rows, ice = [], key = null }) {
  return { rows, ice, key }
}
function apply({ rows, ice, key }, from, to) {
  const source = rows[from],
    target = rows[to]
  if (from === to || !source || target == null || target.length >= 4)
    return null
  if (ice.includes(from) || ice.includes(to)) return null
  if (key && [from, to].includes(rows.length - 1)) return null
  const color = source.at(-1)
  if (target && target.at(-1) !== color) return null
  let count = 1
  while (target.length + count < 4 && source.at(-1 - count) === color) count++
  const left = source.slice(0, -count).replace(/[A-Z]$/, (c) => c.toLowerCase())
  const right = target + color.repeat(count)
  const clear = right === color.repeat(4)
  return {
    rows: rows.map((r, i) =>
      i === from ? left : i === to ? (clear ? '' : right) : r,
    ),
    key: clear && key === color ? null : key,
    ice: clear ? [] : ice,
  }
}
if (typeof module !== 'undefined') module.exports = { initial, apply }
