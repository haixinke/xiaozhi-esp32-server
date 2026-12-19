'use strict'
const $ = (selector) => document.querySelector(selector)
const field = $('#board')
const modal = $('dialog')
const art = { p: 1, b: 4, g: 2, y: 0, c: 5 }
const names = { p: '粉', b: '蓝', g: '绿', y: '黄', c: '棕' }
const key = 'egg-hug-level-v1'
let level,
  board,
  historyBoards,
  selected,
  busy = false
const audio = createGameSound()
$('#sound').onclick = () => {
  const enabled = audio.toggle()
  $('#sound').setAttribute('aria-pressed', String(enabled))
  $('#mute').style.display = enabled ? 'none' : ''
  audio.play('select')
}

function start(index) {
  level = index
  board = levels[index]
  historyBoards = []
  $('#level').textContent = '第 ' + (level + 1) + ' 关'
  field.style.setProperty('--rows', board.length)
  try {
    localStorage.setItem(key, level)
  } catch {}
  render()
}

function render(source = -1, hint = -1, message = '') {
  selected = source
  const total = levels[level].join('').length / 4
  const collected = total - board.join('').length / 4
  const score = $('#score')
  const label = $('#score span')
  label.textContent = collected + ' / ' + total
  score.title = '已收集 ' + label.textContent
  score.replaceChildren(
    label,
    ...Array.from({ length: collected }, () => {
      const star = document.createElement('i')
      star.className = 'star'
      return star
    }),
  )
  $('#undo').disabled = !historyBoards.length
  $('#message').textContent =
    message ||
    (source < 0 ? '点选蛋托，凑齐 4 颗同色蛋' : '再点发光的蛋托，移动同色蛋')
  field.replaceChildren(
    ...board.map((row, i) => {
      const tray = document.createElement('button')
      tray.className = 'tray'
      tray.setAttribute(
        'aria-label',
        '蛋托 ' +
          (i + 1) +
          ' ' +
          ([...row].map((c) => names[c]).join('') || '空'),
      )
      const valid = source >= 0 && move(board, source, i)
      if (valid && (hint < 0 || hint === i)) tray.classList.add('target')
      for (let j = 0; j < 4; j++) {
        const slot = document.createElement('span')
        slot.className = 'slot'
        const color = row[j]
        if (color) {
          const egg = document.createElement('img')
          egg.src = 'egg-' + art[color] + '.png'
          egg.alt = names[color] + '蛋'
          egg.className = color
          slot.append(egg)
          if (source === i && row.slice(j) === color.repeat(row.length - j))
            slot.classList.add('picked')
        }
        tray.append(slot)
      }
      tray.onclick = () => tap(i)
      return tray
    }),
  )
}

function animate(el, frames, duration, delay = 0) {
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches
  return el.animate(frames, {
    duration: reduce ? 1 : duration,
    delay: reduce ? 0 : delay,
    fill: 'both',
    easing: 'ease-in-out',
  }).finished
}

function fly(el, slot, index) {
  const delay = index * 42
  const duration = 320
  const landing = 0.85
  audio.play('jump', index, delay / 1000)
  audio.play('land', index, (delay + duration * landing) / 1000)
  const a = el.parentNode.getBoundingClientRect()
  const b = slot.getBoundingClientRect()
  const x = b.left - a.left,
    y = b.top - a.top
  slot.append(el)
  return animate(
    el,
    [
      {
        transform:
          'translate(' +
          -x +
          'px,' +
          (-y - a.height * 0.16) +
          'px) rotate(6deg)',
      },
      {
        transform:
          'translate(' + -x / 2 + 'px,' + (-y / 2 - 40) + 'px) rotate(-12deg)',
      },
      { transform: 'scale(1.15,.8)', offset: landing },
      { transform: 'none' },
    ],
    duration,
    delay,
  )
}

async function merge(tray) {
  const pitch = clearStreak(historyBoards, board) - 1
  audio.play('merge', pitch)
  const eggs = [...tray.querySelectorAll('img')]
  tray.classList.remove('target')
  tray.classList.add('merging')
  const trail = starlight(eggs, $('#score'))
  await Promise.all(
    eggs.map((el, i) =>
      animate(
        el,
        [
          { transform: 'none' },
          { transform: 'none', offset: 0.48 },
          {
            transform: 'translateX(' + (1.5 - i) * 71.43 + '%) scale(1.14)',
            opacity: 1,
          },
          {
            transform: 'translateX(' + (1.5 - i) * 71.43 + '%) scale(.35)',
            opacity: 0,
          },
        ],
        680,
      ),
    ),
  )
  await trail
  audio.play('jar', pitch)
}

async function tap(i) {
  if (busy) return
  if (selected === i) return render()
  const result = selected >= 0 && move(board, selected, i)
  if (!result) {
    if (!board[i]) {
      audio.play('blocked')
      return render(-1, -1, '先点有蛋的托盘')
    }
    const possible = board.some((_, j) => move(board, i, j))
    audio.play(possible && selected < 0 ? 'select' : 'blocked')
    return render(i, -1, possible ? '' : '这组暂时放不下，试试其他蛋托')
  }
  busy = true
  $('#message').textContent = ''
  try {
    const tray = field.children[i]
    tray.style.zIndex = 2
    const moving = [...field.children[selected].querySelectorAll('img')].slice(
      -result.count,
    )
    await Promise.all(
      moving.map((el, j) => fly(el, tray.children[board[i].length + j], j)),
    )
    if (result.clear) await merge(tray)
    historyBoards = [...historyBoards, board]
    board = result.board
    const path = solve(board)
    render(-1, -1, path ? '' : '这条路走不通了，试试撤回')
    if (path?.length === 0) menu(true)
  } finally {
    busy = false
  }
}

function menu(won) {
  if (busy && !won) return
  if (won) audio.play('win', 0, 0.24)
  const last = level === levels.length - 1
  $('h2').textContent = won
    ? last
      ? '第 10 关完成！'
      : '抱抱成功！'
    : '选择关卡'
  $('#choices').replaceChildren(
    ...levels.map((_, i) => {
      const button = document.createElement('button')
      button.textContent = i + 1
      button.onclick = () => {
        modal.close()
        start(i)
      }
      return button
    }),
  )
  $('#back').textContent = won ? (last ? '从头再玩' : '下一关') : '继续游戏'
  $('#back').onclick = () => {
    modal.close()
    if (won) start((level + 1) % levels.length)
  }
  modal.showModal()
}
modal.oncancel = (event) => {
  if (!board.some(Boolean)) event.preventDefault()
}
$('#level').onclick = () => menu(false)
$('#hint').onclick = () => {
  if (busy) return
  const step = solve(board)?.[0]
  if (!step) return render(-1, -1, '这条路走不通了，试试撤回')
  render(...step, '点发光的蛋托，把选中的蛋移过去')
}
$('#reset').onclick = () => {
  if (!busy) start(level)
}
$('#undo').onclick = () => {
  if (busy || !historyBoards.length) return
  board = historyBoards.at(-1)
  historyBoards = historyBoards.slice(0, -1)
  render()
}
let saved = 0
try {
  saved = Number(localStorage.getItem(key))
} catch {}
start(levels[saved] ? saved : 0)
