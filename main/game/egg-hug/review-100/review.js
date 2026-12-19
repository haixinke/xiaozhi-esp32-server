'use strict'
const $ = (s) => document.querySelector(s)
const scenes = [
  ['room', '孵蛋房', 11],
  ['forest', '森林小屋', 21],
  ['cloud', '云朵乐园', 46],
  ['sea', '海边小屋', 61],
  ['night', '星空梦境', 100],
]
const sprites = {
  p: ['粉花', 1],
  b: ['蓝星', 4],
  g: ['四叶草', 2],
  y: ['黄冠', 0],
  c: ['可可', 5],
  o: ['橘子光环', 'orange'],
  v: ['紫罗兰', 'violet'],
  mystery: ['神秘蛋', 'mystery'],
  lock: ['木锁', 'lock'],
  ice: ['冰框', 'ice'],
}
const img = (key) => (key === 'room' ? '../room.jpg' : 'art/' + key + '.webp')
const sprite = (key) => {
  const [name, id] = sprites[key]
  const src = typeof id === 'number' ? '../egg-' + id + '.png' : img(id)
  return { src, name, css: key + (typeof id === 'number' ? ' old' : ' new') }
}
function piece(k, extra = '') {
  const { src, name, css } = sprite(k)
  return (
    '<img class="' +
    css +
    ' ' +
    extra +
    '" src="' +
    src +
    '" alt="' +
    name +
    '">'
  )
}
const storageKey = 'egg-hug:review:1'
let notes = {}
try {
  notes = JSON.parse(localStorage.getItem(storageKey)) || {}
} catch {}
const objects = [
  ...scenes.map(([k, n]) => [k, n]),
  ...Object.entries(sprites).map(([k, [n]]) => [k, n]),
]
for (const [key, name] of objects) $('#asset').add(new Option(name, key))
function loadNote() {
  const item = notes[$('#asset').value]
  $('#status').value = item?.status || '待审核'
  $('#note').value = item?.note || ''
  $('#count').textContent =
    objects.filter(([id]) => notes[id] && notes[id].status !== '待审核')
      .length +
    ' / ' +
    objects.length +
    ' 已审'
}
function save() {
  const key = $('#asset').value
  notes = {
    ...notes,
    [key]: { status: $('#status').value, note: $('#note').value },
  }
  try {
    localStorage.setItem(storageKey, JSON.stringify(notes))
  } catch {
    $('#saved').textContent = '请在关闭页面前导出'
  }
  loadNote()
}
$('#asset').onchange = loadNote
$('#status').onchange = save
$('#note').oninput = save
$('#export').onclick = () => {
  const items = objects.map(([key, name]) => ({
    key,
    name,
    status: '待审核',
    note: '',
    ...notes[key],
  }))
  const a = document.createElement('a')
  a.href = URL.createObjectURL(
    new Blob([JSON.stringify(items, null, 2)], { type: 'application/json' }),
  )
  a.download = 'egg-hug-review.json'
  a.click()
  setTimeout(() => URL.revokeObjectURL(a.href), 1000)
}
for (const [key, name, id] of scenes) {
  const b = document.createElement('button')
  b.innerHTML = '<img src="' + img(key) + '" alt="">' + name
  b.onclick = () => openLevel(id)
  $('#scenes').append(b)
}
for (const [key, [name]] of Object.entries(sprites)) {
  const a = document.createElement('a')
  a.href = sprite(key).src
  a.target = '_blank'
  a.innerHTML = piece(key) + name
  a.onclick = () => {
    $('#asset').value = key
    loadNote()
  }
  $('#sprites').append(a)
}
for (const { id } of candidates) $('#jump').add(new Option(id, id))
let current, step
function openLevel(id) {
  current = candidates[id - 11]
  const chapter = Math.floor((id - 1) / 20)
  const [key] = scenes[chapter]
  $('#jump').value = id
  $('#asset').value = key
  loadNote()
  ;[...$('#scenes').children].forEach((el, i) =>
    el.classList.toggle('active', i === chapter),
  )
  $('.phone').className = 'phone ' + key
  $('.phone').style.backgroundImage = 'url(' + img(key) + ')'
  $('#raw').href = img(key)
  $('#level').textContent = '第 ' + id + ' 关'
  draw(0)
}
function draw(n) {
  step = n
  const { rows, key, ice } = current.solution
    .slice(0, n)
    .reduce((s, m) => apply(s, ...m), initial(current))
  const grid = $('#board')
  const cols = rows.length >= 7 ? 2 : 1
  grid.style.setProperty('--cols', cols)
  grid.style.setProperty('--lines', Math.ceil(rows.length / cols))
  grid.classList.toggle('dual', cols === 2)
  grid.innerHTML = rows
    .map((row, i) => {
      const locked = key && i === rows.length - 1
      const slots = Array.from({ length: 4 }, (_, j) => {
        const c = row[j]
        const egg = c ? piece(/[A-Z]/.test(c) ? 'mystery' : c) : ''
        const frame =
          ice.includes(i) && j === row.length - 1 ? piece('ice') : ''
        return '<span class="slot">' + egg + frame + '</span>'
      }).join('')
      return (
        '<div class="tray">' +
        slots +
        (locked
          ? '<div class="seal">' +
            piece('lock') +
            piece(key, 'key') +
            '×4</div>'
          : '') +
        '</div>'
      )
    })
    .join('')
  const next = current.solution[n]
  $('#prev').disabled = !n
  $('#next').disabled = !next
  $('#progress').textContent = n + ' / ' + current.solution.length
  const hidden = (rows.join('').match(/[A-Z]/g) || []).length
  $('#message').textContent = !next
    ? '抱抱成功！'
    : ice.length
      ? '消除一组，融化冰框'
      : key
        ? '集齐' + sprites[key][0] + '蛋，打开木锁'
        : hidden
          ? '移开右边的蛋，揭开问号'
          : '凑齐 4 颗同色蛋'
  $('#details').textContent =
    (next
      ? '下一步从第 ' +
        (next[0] + 1) +
        ' 托移到第 ' +
        (next[1] + 1) +
        ' 托。按行从左到右编号。'
      : '本关已清空。') +
    ' 剩余 ' +
    rows.join('').length +
    ' 颗，含 ' +
    hidden +
    ' 颗神秘蛋、' +
    ice.length +
    ' 颗冰冻蛋。' +
    (key ? '解锁需要凑齐 4 颗' + sprites[key][0] + '蛋。' : '')
}
$('#jump').onchange = (e) => openLevel(Number(e.target.value))
$('#prev').onclick = () => draw(step - 1)
$('#next').onclick = () => draw(step + 1)
$('#reset').onclick = () => draw(0)
openLevel(100)
