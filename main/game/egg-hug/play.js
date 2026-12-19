'use strict'
const $ = (selector) => document.querySelector(selector)
const field = $('#board')
const modal = $('#panel')
const engine = EggEngine
const levels = engine.levels

// 七色蛋与机关素材表：旧素材沿用原 egg-*.png，新素材直接使用彩色原图。
const art = {
  p: 'egg-1.png',
  b: 'egg-4.png',
  g: 'egg-2.png',
  y: 'egg-0.png',
  c: 'egg-5.png',
  o: 'art/orange.webp',
  v: 'art/violet.webp',
}
const names = {
  p: '粉花',
  b: '蓝星',
  g: '四叶草',
  y: '黄冠',
  c: '可可',
  o: '橘子光环',
  v: '紫罗兰',
}
const scenes = [
  { key: 'room', name: '阳光孵蛋房', src: 'room.jpg' },
  { key: 'forest', name: '森林小屋', src: 'art/forest.webp' },
  { key: 'cloud', name: '云朵乐园', src: 'art/cloud.webp' },
  { key: 'sea', name: '海边小屋', src: 'art/sea.webp' },
  { key: 'night', name: '星空梦境', src: 'art/night.webp' },
]
const sceneSrc = scenes.map((s) => s.src)
const sceneStatus = scenes.map(() => 'idle')
const sceneFallback = 'room.jpg'

let progress = loadProgress()
let level
let state
let historyStates = []
let selected = -1
let busy = false
let version = 0
let searchSeq = 0
let worker = null
let workerBroken = false

const audio = createGameSound()

// 读取存档：优先 v2，缺失时迁移旧版零基索引；任何异常回退到第 1 关。
function loadProgress() {
  let rawV2 = null
  let legacy = null
  try {
    rawV2 = localStorage.getItem(EggProgress.KEY)
    legacy = localStorage.getItem(EggProgress.LEGACY_KEY)
  } catch {}
  return EggProgress.normalize(rawV2, legacy)
}

function saveProgress() {
  try {
    localStorage.setItem(EggProgress.KEY, EggProgress.serialize(progress))
  } catch {}
}

// 场景按章节切换，仅预加载当前章与下一章，失败时回退到 room.jpg。
function sceneFor(id) {
  return scenes[EggProgress.chapterOf(id)]
}

function applyScene() {
  const scene = sceneFor(level.id)
  const chapter = EggProgress.chapterOf(level.id)
  const src = sceneSrc[chapter]
  document.documentElement.style.setProperty('--scene', 'url("' + src + '")')
  $('main').dataset.scene = src === sceneFallback ? 'room' : scene.key
}

function preloadScene(chapter) {
  if (chapter < 0 || chapter >= scenes.length) return
  if (sceneStatus[chapter] !== 'idle') return
  sceneStatus[chapter] = 'loading'
  const img = new Image()
  img.onload = () => {
    sceneStatus[chapter] = 'ok'
  }
  img.onerror = () => {
    sceneStatus[chapter] = 'error'
    sceneSrc[chapter] = sceneFallback
    if (EggProgress.chapterOf(level.id) === chapter) applyScene()
  }
  img.src = scenes[chapter].src
}

function ensureScene(chapter) {
  preloadScene(chapter)
  preloadScene(chapter + 1)
}

// 音效开关默认静音，与原版一致。
$('#sound').onclick = () => {
  const enabled = audio.toggle()
  $('#sound').setAttribute('aria-pressed', String(enabled))
  $('#mute').style.display = enabled ? 'none' : ''
  audio.play('select')
}

function introMessage() {
  if (state.ice.length) return '消除一组，融化冰框'
  if (state.key) return '集齐' + names[state.key] + '蛋，打开木锁'
  if (state.rows.join('').match(/[A-Z]/)) return '移开右边的蛋，揭开问号'
  return '点选蛋托，凑齐 4 颗同色蛋'
}

// 开始或重新开始指定关号：读取关卡模板，清空历史、选中与提示。
function start(id) {
  const target = levels.find((l) => l.id === id) || levels[0]
  level = target
  state = engine.initial(target)
  historyStates = []
  selected = -1
  engine.clearIndexCache()
  bumpVersion()
  ensureScene(EggProgress.chapterOf(level.id))
  applyScene()
  progress = { ...progress, currentId: level.id }
  saveProgress()
  $('#level').textContent = '第 ' + level.id + ' 关'
  render(-1, -1, '')
}

function bumpVersion() {
  version++
  searchSeq++
  return version
}

function pieceMarkup(char) {
  const upper = char >= 'A' && char <= 'Z'
  if (upper) {
    return (
      '<img class="mystery new" data-piece src="art/mystery.webp" alt="神秘蛋">'
    )
  }
  const color = char
  const isOld = color in { p: 1, b: 1, g: 1, y: 1, c: 1 }
  const cls = color + (isOld ? ' old' : ' new')
  return (
    '<img class="' +
    cls +
    '" data-piece src="' +
    art[color] +
    '" alt="' +
    names[color] +
    '蛋">'
  )
}

function renderSourcePieces(row, i, source) {
  return Array.from({ length: 4 }, (_, j) => {
    const char = row[j]
    if (!char) return '<span class="slot"></span>'
    const range = engine.topRun(state, i)
    const picked =
      source === i &&
      j >= row.length - range &&
      char === char.toLowerCase() &&
      range > 0
    const ice =
      state.ice.includes(i) && j === row.length - 1
        ? '<img class="ice new" src="art/ice.webp" alt="" aria-hidden="true">'
        : ''
    return (
      '<span class="slot' +
      (picked ? ' picked' : '') +
      '">' +
      pieceMarkup(char) +
      ice +
      '</span>'
    )
  }).join('')
}

function renderTray(i, source, hint) {
  const row = state.rows[i]
  const last = state.rows.length - 1
  const locked = !!state.key && i === last
  const label =
    [...row]
      .map((ch) => (ch >= 'A' && ch <= 'Z' ? '神秘蛋' : names[ch]))
      .join('') || '空'
  const status = locked
    ? '，已上锁，需集齐' + names[state.key] + '蛋'
    : state.ice.includes(i)
      ? '，冰冻中'
      : ''
  const valid = source >= 0 && engine.apply(state, source, i)
  const isTarget = valid && (hint < 0 || hint === i)
  const seal = locked
    ? '<div class="seal" aria-hidden="true">' +
      '<img class="lock new" src="art/lock.webp" alt="">' +
      (function () {
        const key = state.key
        const isOld = key in { p: 1, b: 1, g: 1, y: 1, c: 1 }
        return (
          '<img class="key ' +
          key +
          (isOld ? ' old' : ' new') +
          '" src="' +
          art[key] +
          '" alt="">'
        )
      })() +
      '<span>×4</span></div>'
    : ''
  return (
    '<button class="tray' +
    (isTarget ? ' target' : '') +
    (state.ice.includes(i) ? ' iced' : '') +
    (locked ? ' locked' : '') +
    '" data-tray="' +
    i +
    '" aria-label="蛋托 ' +
    (i + 1) +
    ' ' +
    label +
    status +
    '">' +
    renderSourcePieces(row, i, source) +
    seal +
    '</button>'
  )
}

function renderStars(count) {
  const score = $('#score')
  const label = $('#score span')
  const total = Math.round(initialEggs() / 4)
  label.textContent = count + ' / ' + total
  score.title = '已收集 ' + label.textContent
  const stars = []
  const rows = Math.ceil(count / 3)
  for (let i = 0; i < count; i++) {
    const star = document.createElement('i')
    star.className = 'star'
    const fromBottom = Math.floor(i / 3)
    const posInRow = i - fromBottom * 3
    const isTop = fromBottom === rows - 1
    const inRow = isTop ? count - fromBottom * 3 : 3
    const startCol = 1 + (6 - inRow * 2) / 2 + posInRow * 2
    star.style.gridColumn = startCol + ' / span 2'
    star.style.gridRow = String(3 - fromBottom)
    stars.push(star)
  }
  score.replaceChildren(label, ...stars)
}

function initialEggs() {
  return engine.countEggs(engine.initial(level))
}

function render(source = -1, hint = -1, message = '') {
  selected = source
  const total = initialEggs()
  const collected = (total - engine.countEggs(state)) / 4
  renderStars(collected)
  const cols = state.rows.length >= 7 ? 2 : 1
  const lines = Math.ceil(state.rows.length / cols)
  field.style.setProperty('--cols', cols)
  field.style.setProperty('--lines', lines)
  field.classList.toggle('dual', cols === 2)
  $('#undo').disabled = !historyStates.length
  $('#message').textContent =
    message ||
    (source < 0 ? introMessage() : '再点发光的蛋托，移动同色蛋')
  field.innerHTML = state.rows
    .map((_, i) => renderTray(i, source, hint))
    .join('')
  ;[...field.children].forEach((tray, i) => {
    tray.onclick = () => tap(i)
  })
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

function wait(ms) {
  const reduce = matchMedia('(prefers-reduced-motion: reduce)').matches
  return new Promise((resolve) => setTimeout(resolve, reduce ? 0 : ms))
}

function fly(el, slot, index) {
  const delay = index * 42
  const duration = 320
  const landing = 0.85
  audio.play('jump', index, delay / 1000)
  audio.play('land', index, (delay + duration * landing) / 1000)
  const a = el.parentNode.getBoundingClientRect()
  const b = slot.getBoundingClientRect()
  const x = b.left - a.left
  const y = b.top - a.top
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
        transform: 'translate(' + -x / 2 + 'px,' + (-y / 2 - 40) + 'px) rotate(-12deg)',
      },
      { transform: 'scale(1.15,.8)', offset: landing },
      { transform: 'none' },
    ],
    duration,
    delay,
  )
}

function clearStreakFor(currentBefore) {
  return clearStreak(
    historyStates.map((item) => item),
    currentBefore,
  )
}

async function mergeTray(tray, stateBefore) {
  const pitch = clearStreakFor(stateBefore) - 1
  audio.play('merge', pitch)
  const eggs = [...tray.querySelectorAll('[data-piece]')]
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

async function releaseMechanisms(result) {
  const tasks = []
  if (result.thawed) {
    audio.play('thaw')
    for (const img of field.querySelectorAll('.slot img.ice')) {
      tasks.push(
        animate(
          img,
          [
            { opacity: 1, transform: 'none' },
            { opacity: 0, transform: 'scale(.78)' },
          ],
          200,
        ),
      )
    }
  }
  if (result.unlocked) {
    audio.play('unlock')
    const seal = field.querySelector('.tray.locked .seal')
    if (seal) {
      tasks.push(
        animate(
          seal,
          [
            { opacity: 1, transform: 'none' },
            { opacity: 0, transform: 'scale(.85)' },
          ],
          200,
        ),
      )
    }
  }
  return tasks
}

async function revealSource(tray) {
  const slots = [...tray.querySelectorAll('.slot')]
  let target = null
  for (let i = slots.length - 1; i >= 0; i--) {
    if (slots[i].querySelector('.mystery')) {
      target = slots[i].querySelector('.mystery')
      break
    }
  }
  if (!target) return
  await wait(150)
  audio.play('reveal')
  await animate(
    target,
    [
      { opacity: 1, transform: 'none' },
      { opacity: 0, transform: 'scale(.45)' },
    ],
    160,
  )
}
function popInRevealed(index) {
  const tray = field.children[index]
  if (!tray) return
  const slots = [...tray.querySelectorAll('.slot')]
  for (let i = slots.length - 1; i >= 0; i--) {
    const piece = slots[i].querySelector('[data-piece]')
    if (piece) {
      animate(
        piece,
        [
          { opacity: 0, transform: 'scale(.45) translateY(10%)' },
          { opacity: 1, transform: 'scale(1.08) translateY(0)', offset: 0.7 },
          { opacity: 1, transform: 'none' },
        ],
        240,
      )
      return
    }
  }
}

function blockedMessage(i) {
  const row = state.rows[i]
  const last = state.rows.length - 1
  if (state.ice.includes(i)) return '这托被冻住了，先消除一组同色蛋'
  if (state.key && i === last)
    return '这托被木锁锁住了，集齐' + names[state.key] + '蛋解锁'
  if (!row) return '先点有蛋的托盘'
  if (/[A-Z]$/.test(row)) return '先移开右边的蛋，揭开问号'
  return '这组暂时放不下，试试其他蛋托'
}

function tap(i) {
  if (busy || !state) return
  if (selected === i) return render(-1, -1, '')
  if (selected >= 0) {
    const result = engine.apply(state, selected, i)
    if (result) return performMove(selected, i, result).catch(() => {})
    if (canSelect(i)) {
      audio.play('select')
      return render(i, -1, '')
    }
    audio.play('blocked')
    return render(selected, -1, blockedMessage(i))
  }
  if (canSelect(i)) {
    audio.play('select')
    return render(i, -1, '')
  }
  audio.play('blocked')
  return render(-1, -1, blockedMessage(i))
}

function canSelect(i) {
  if (engine.topRun(state, i) <= 0) return false
  return state.rows.some((_, j) => engine.apply(state, i, j))
}

async function performMove(from, to, result) {
  busy = true
  bumpVersion()
  const before = state
  const targetRowBefore = before.rows[to]
  $('#message').textContent = ''
  try {
    const sourceTray = field.children[from]
    const targetTray = field.children[to]
    targetTray.style.zIndex = 2
    const moving = [...sourceTray.querySelectorAll('[data-piece]')].slice(
      -result.count,
    )
    await Promise.all(
      moving.map((el, j) => fly(el, targetTray.children[targetRowBefore.length + j], j)),
    )
    const tasks = []
    if (result.clear) tasks.push(mergeTray(targetTray, before))
    tasks.push(...(await releaseMechanisms(result)))
    // 揭晓动画在移动蛋落地后延迟开始，避免遮住飞行中的蛋。
    if (result.revealed) tasks.push(revealSource(sourceTray))
    if (tasks.length) await Promise.all(tasks)
    historyStates = [...historyStates, before]
    state = result.state
    const messages = []
    if (result.revealed) messages.push('揭开了神秘蛋')
    if (result.thawed) messages.push('冰框融化')
    if (result.unlocked) messages.push('木锁打开')
    if (result.clear && !result.thawed && !result.unlocked)
      messages.push('消除一组')
    render(-1, -1, messages.length ? messages.join('，') + '！' : '')
    if (result.revealed) popInRevealed(from)
    if (engine.solved(state)) {
      handleWin()
      return
    }
  } finally {
    busy = false
  }
  scheduleDeadCheck()
}

function handleWin(silent = false) {
  progress = EggProgress.withCleared(progress, level.id)
  saveProgress()
  if (!silent) {
    audio.play('win', 0, 0.24)
    if (level.id % 20 === 0) audio.play('chapter', 0, 0.36)
  }
  const chapter = EggProgress.chapterOf(level.id)
  const info = $('#chapter-info')
  const bar = $('#chapter-bar')
  const choices = $('#choices')
  const actions = $('#actions')
  bar.replaceChildren()
  choices.replaceChildren()
  actions.hidden = false
  bar.hidden = true
  choices.hidden = true
  choices.classList.remove('selecting')
  $('h2').textContent = '第 ' + level.id + ' 关完成！'
  if (level.id === 100) {
    info.hidden = false
    info.textContent = EggProgress.allCleared(progress)
      ? '全部 100 关完成！'
      : '星空梦境 通关'
    const again = document.createElement('button')
    again.id = 'back'
    again.textContent = '从头再玩'
    again.onclick = () => {
      modal.close()
      start(1)
    }
    const pick = document.createElement('button')
    pick.id = 'pick'
    pick.textContent = '选关'
    pick.onclick = () => openSelect(EggProgress.chapterOf(level.id))
    actions.replaceChildren(again, pick)
  } else {
    const nextChapter =
      level.id % 20 === 0 ? scenes[chapter + 1].name : null
    info.hidden = false
    info.textContent = nextChapter
      ? '已完成「' + scenes[chapter].name + '」，下一章：' + nextChapter
      : '抱抱成功！'
    const next = document.createElement('button')
    next.id = 'back'
    next.textContent = '下一关'
    next.onclick = () => {
      modal.close()
      start(level.id + 1)
    }
    const pick = document.createElement('button')
    pick.id = 'pick'
    pick.textContent = '选关'
    pick.onclick = () => openSelect(EggProgress.chapterOf(level.id + 1))
    actions.replaceChildren(next, pick)
  }
  if (!modal.open) modal.showModal()
}

function openSelect(chapter = EggProgress.chapterOf(level.id)) {
  const won = engine.solved(state)
  const bar = $('#chapter-bar')
  const info = $('#chapter-info')
  const choices = $('#choices')
  const actions = $('#actions')
  $('h2').textContent = '选择关卡'
  bar.hidden = false
  info.hidden = false
  choices.hidden = false
  actions.hidden = false
  bar.replaceChildren(
    ...scenes.map((scene, index) => {
      const tab = document.createElement('button')
      tab.className = 'chapter-tab' + (index === chapter ? ' active' : '')
      tab.textContent = scene.name
      tab.setAttribute('aria-pressed', String(index === chapter))
      tab.onclick = () => openSelect(index)
      return tab
    }),
  )
  const done = progress.cleared.filter(
    (id) => EggProgress.chapterOf(id) === chapter,
  ).length
  info.textContent =
    '第 ' + (chapter + 1) + ' 章 · ' +
    scenes[chapter].name +
    '　已完成 ' + done + ' / 20'
  choices.replaceChildren(
    ...Array.from({ length: 20 }, (_, k) => {
      const id = chapter * 20 + k + 1
      const button = document.createElement('button')
      button.className = 'level-choice'
      if (id === level.id) {
        button.classList.add('current')
        button.setAttribute('aria-current', 'true')
      }
      if (EggProgress.isCleared(progress, id)) button.classList.add('cleared')
      button.setAttribute('aria-label', '第 ' + id + ' 关' + (EggProgress.isCleared(progress, id) ? '，已通过' : ''))
      const num = document.createElement('span')
      num.textContent = String(id)
      button.append(num)
      if (EggProgress.isCleared(progress, id)) {
        const check = document.createElement('span')
        check.className = 'check'
        check.setAttribute('aria-hidden', 'true')
        check.textContent = '✓'
        button.append(check)
      }
      button.onclick = () => {
        modal.close()
        start(id)
      }
      return button
    }),
  )
  const back = $('#back')
  back.textContent = won ? '返回' : '继续游戏'
  back.onclick = () => {
    if (won) return handleWin(true)
    modal.close()
  }
  actions.replaceChildren(back)
  if (!modal.open) modal.showModal()
}

// 提示搜索：优先使用参考解缓存，偏离路径后在 HTTP 下用 Worker，file:// 下分片执行。
function applyHintResult(result, requestId) {
  if (requestId !== searchSeq) return
  if (result.status === 'dead') {
    render(-1, -1, '这条路走不通了，试试撤回')
    return
  }
  if (result.status !== 'solved' || !result.path || !result.path.length) {
    render(selected, -1, '暂时没找到提示，可以试试撤回')
    return
  }
  const [from, to] = result.path[0]
  if (!engine.apply(state, from, to)) {
    render(selected, -1, '暂时没找到提示，可以试试撤回')
    return
  }
  render(from, to, '点发光的蛋托，把选中的蛋移过去')
}

function canUseWorker() {
  return (
    /^https?:$/.test(location.protocol) &&
    typeof Worker !== 'undefined'
  )
}

function runWorkerSearch(request, onDone, onError) {
  if (workerBroken) return false
  if (!worker) {
    try {
      worker = new Worker('hint-worker.js')
    } catch {
      workerBroken = true
      return false
    }
  }
  worker.onmessage = (event) => {
    const data = event.data || {}
    if (data.requestId !== searchSeq) return
    if (data.id !== level.id || data.key !== engine.orderedKey(state)) return
    if (document.hidden) return
    onDone(data, data.requestId)
  }
  worker.onerror = () => {
    workerBroken = true
    try {
      worker.terminate()
    } catch {}
    worker = null
    onError()
  }
  worker.postMessage(request)
  return true
}

function runSlicedSearch(levelRef, stateRef, requestId, options, onDone) {
  const gen = engine.hintSearch(levelRef, stateRef, options)
  function tick() {
    if (requestId !== searchSeq || levelRef.id !== level.id) return
    const begin = performance.now()
    let step
    do {
      step = gen.next()
      if (step.done) {
        if (requestId !== searchSeq) return
        if (document.hidden) return
        onDone(step.value, requestId)
        return
      }
    } while (performance.now() - begin < 6)
    setTimeout(tick, 0)
  }
  setTimeout(tick, 0)
}

function requestSearch(onDone, options) {
  const requestId = ++searchSeq
  const id = level.id
  const snapshot = state
  const key = engine.orderedKey(snapshot)
  const levelRef = level
  const hit = engine.buildSolutionIndex(levelRef).get(key)
  if (hit) {
    if (hit.length === 0) {
      onDone({ status: 'solved', path: [] }, requestId)
      return requestId
    }
    const [from, to] = hit[0]
    if (engine.apply(snapshot, from, to)) {
      onDone({ status: 'solved', path: hit.map((m) => [...m]) }, requestId)
      return requestId
    }
  }
  if (canUseWorker()) {
    const fallback = () => {
      if (requestId !== searchSeq) return
      runSlicedSearch(levelRef, snapshot, requestId, options, (result, rid) => {
        if (engine.orderedKey(state) !== key) return
        onDone(result, rid)
      })
    }
    const ok = runWorkerSearch(
      {
        id,
        requestId,
        state: snapshot,
        maxStates: options.maxStates,
        maxMs: options.maxMs,
      },
      onDone,
      fallback,
    )
    if (ok) return requestId
  }
  runSlicedSearch(levelRef, snapshot, requestId, options, (result, rid) => {
    if (engine.orderedKey(state) !== key) return
    onDone(result, rid)
  })
  return requestId
}

function scheduleDeadCheck() {
  if (busy || !state) return
  if (!engine.legalMoves(state).length) {
    render(-1, -1, '这条路走不通了，试试撤回')
    return
  }
  const v = version
  requestSearch(
    (result, requestId) => {
      if (requestId !== searchSeq || v !== version) return
      if (result.status === 'dead')
        render(-1, -1, '这条路走不通了，试试撤回')
    },
    { maxStates: 15000, maxMs: 280 },
  )
}

modal.oncancel = (event) => {
  if (engine.solved(state)) event.preventDefault()
}

$('#level').onclick = () => {
  if (busy) return
  openSelect()
}

$('#hint').onclick = () => {
  if (busy) return
  const v = version
  requestSearch(
    (result, requestId) => {
      if (requestId !== searchSeq || v !== version) return
      applyHintResult(result, requestId)
    },
    { maxStates: 40000, maxMs: 800 },
  )
}

$('#reset').onclick = () => {
  if (busy) return
  const id = level.id
  start(id)
}

$('#undo').onclick = () => {
  if (busy || !historyStates.length) return
  const previous = historyStates[historyStates.length - 1]
  historyStates = historyStates.slice(0, -1)
  state = previous
  bumpVersion()
  audio.play('select')
  render(-1, -1, '')
}

// 初始启动：读取进度并进入存档中的关卡；刷新后回到本关初始布局。
start(progress.currentId)
