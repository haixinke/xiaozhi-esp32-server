// 百关功能回归：机关、撤回、提示、选关、存档、布局、颜色与音效。
// 运行：NODE_PATH=<playwright> CHROME_PATH=<chrome> node qa/features.cjs
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const { pathToFileURL } = require('node:url')
const { resolve } = require('node:path')

const KEY = 'egg-hug-progress-v2'
const URL = pathToFileURL(resolve(__dirname, '../index.html')).href

async function run() {
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_PATH,
  })
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } })
    page.setDefaultTimeout(10000)
    const errors = []
    page.on('pageerror', (e) => errors.push('pageerror: ' + e.message))
    page.on('console', (m) => {
      if (m.type() === 'error') errors.push('console: ' + m.text())
    })
    await page.goto(URL)
    await page.waitForTimeout(200)

    async function goto(id, cleared = []) {
      await page.evaluate(
        ([key, id, cleared]) =>
          localStorage.setItem(
            key,
            JSON.stringify({ version: 2, currentId: id, cleared }),
          ),
        [KEY, id, cleared],
      )
      await page.reload()
      await page.waitForTimeout(150)
    }
    async function tap(a, b) {
      await page.locator('.tray').nth(a).click()
      await page.locator('.tray').nth(b).click()
      await page.waitForFunction(() => !busy)
    }

    // 1. 刷新恢复与旧存档迁移
    await page.evaluate(() => localStorage.clear())
    await page.reload()
    assert.equal(await page.textContent('#level'), '第 1 关')
    await page.evaluate(() => {
      localStorage.clear()
      localStorage.setItem('egg-hug-level-v1', '6')
    })
    await page.reload()
    await page.waitForTimeout(150)
    assert.equal(await page.textContent('#level'), '第 7 关')
    assert.deepEqual(
      await page.evaluate((k) => JSON.parse(localStorage.getItem(k)), KEY),
      { version: 2, currentId: 7, cleared: [] },
    )
    // 不存在的已完成关卡不会因跳关被伪造
    await page.click('#level')
    assert.equal(await page.locator('.chapter-tab').count(), 5)
    assert.equal(await page.locator('.level-choice').count(), 20)
    assert.equal(await page.locator('.level-choice.cleared').count(), 0)
    await page.locator('.chapter-tab').nth(4).click()
    assert.equal(await page.locator('.level-choice').last().textContent(), '100')
    await page.locator('.level-choice').last().click()
    await page.waitForTimeout(200)
    assert.equal(await page.textContent('#level'), '第 100 关')
    assert.equal(await page.getAttribute('main', 'data-scene'), 'night')
    // 刷新回到本关初始布局
    await page.emulateMedia({ reducedMotion: 'reduce' })
    const initial = await page.evaluate(() => JSON.stringify(state))
    const s100 = await page.evaluate(() => level.solution)
    await tap(...s100[0])
    assert.notEqual(await page.evaluate(() => JSON.stringify(state)), initial)
    await page.reload()
    await page.waitForTimeout(150)
    assert.equal(await page.evaluate(() => JSON.stringify(state)), initial)
    console.log('save / migration / select / refresh OK')

    // 2. 第 46 关揭谜与撤回
    await goto(46)
    await tap(0, 6)
    assert.equal(await page.evaluate(() => state.rows[0]), 'pbo')
    assert.ok(!(await page.locator('.tray').nth(0).innerHTML()).includes('mystery'))
    await page.click('#undo')
    assert.equal(await page.evaluate(() => state.rows[0]), 'pbOb')
    assert.ok((await page.locator('.tray').nth(0).innerHTML()).includes('mystery'))
    console.log('46 reveal / undo OK')

    // 3. 第 61 关木锁与撤回
    await goto(61)
    const s61 = await page.evaluate(() => level.solution.slice(0, 5))
    for (let i = 0; i < 4; i++) await tap(...s61[i])
    assert.equal(await page.evaluate(() => state.key), 'g')
    assert.equal(await page.locator('.seal').count(), 1)
    await tap(...s61[4])
    assert.equal(await page.evaluate(() => state.key), null)
    assert.equal(await page.locator('.seal').count(), 0)
    await page.click('#undo')
    assert.equal(await page.evaluate(() => state.key), 'g')
    assert.equal(await page.locator('.seal').count(), 1)
    console.log('61 lock / undo OK')

    // 4. 第 76 关冰冻、点击限制与撤回
    await goto(76)
    const s76 = await page.evaluate(() => level.solution.slice(0, 2))
    await tap(...s76[0])
    assert.deepEqual(await page.evaluate(() => state.ice), [5])
    assert.equal(await page.locator('img.ice').count(), 1)
    await page.locator('.tray').nth(5).click()
    assert.equal(await page.evaluate(() => selected), -1)
    assert.ok((await page.textContent('#message')).includes('冻住'))
    await tap(...s76[1])
    assert.deepEqual(await page.evaluate(() => state.ice), [])
    assert.equal(await page.locator('img.ice').count(), 0)
    await page.click('#undo')
    assert.deepEqual(await page.evaluate(() => state.ice), [5])
    console.log('76 ice / undo OK')

    // 5. 第 94 关双份消除 8 组、死局提示与撤回
    await goto(94)
    await tap(0, 8)
    await page.waitForTimeout(500)
    assert.ok((await page.textContent('#message')).includes('走不通'))
    await page.click('#undo')
    const s94 = await page.evaluate(() => level.solution)
    let clears = 0
    for (const step of s94) {
      const before = await page.evaluate(() => state.rows.join('').length)
      await tap(...step)
      const after = await page.evaluate(() => state.rows.join('').length)
      if (before - after === 4) clears++
    }
    assert.equal(clears, 8)
    assert.ok((await page.textContent('h2')).includes('第 94 关完成'))
    console.log('94 double clear / dead end OK')

    // 6. 第 100 关关键节点与全部通关文案
    await goto(100, Array.from({ length: 99 }, (_, i) => i + 1))
    const s100b = await page.evaluate(() => level.solution)
    for (let i = 0; i < 6; i++) await tap(...s100b[i])
    assert.equal(await page.evaluate(() => state.ice.length), 0)
    for (let i = 6; i < 15; i++) await tap(...s100b[i])
    assert.equal(await page.evaluate(() => state.key), null)
    for (let i = 15; i < 25; i++) await tap(...s100b[i])
    assert.ok((await page.textContent('h2')).includes('第 100 关完成'))
    assert.ok((await page.textContent('#chapter-info')).includes('全部 100 关完成'))
    await page.click('#pick')
    assert.equal(await page.locator('.level-choice').last().getAttribute('aria-label'), '第 100 关，已通过')
    console.log('100 checkpoints / finale OK')

    // 7. 偏离参考解法后的提示
    await goto(46)
    await tap(1, 6)
    await page.click('#hint')
    await page.waitForFunction(() => document.querySelector('.target'), null, { timeout: 5000 })
    assert.ok((await page.locator('.target').count()) >= 1)
    await page.click('#undo')
    await page.click('#hint')
    await page.waitForFunction(() => document.querySelector('.target'), null, { timeout: 5000 })
    assert.equal(await page.evaluate(() => selected), 0)
    assert.equal(await page.locator('.target').evaluate((el) => [...el.parentElement.children].indexOf(el)), 6)
    console.log('off-path hint OK')

    // 8. 光圈对齐与双列布局（第 16 关）及多屏尺寸
    for (const [width, height] of [[320, 568], [390, 844], [430, 932], [1366, 900]]) {
      await page.setViewportSize({ width, height })
      for (const id of [11, 16, 21, 31, 41, 46, 61, 76, 81, 94, 97, 99, 100]) {
        await goto(id)
        const check = await page.evaluate(() => {
          const board = document.querySelector('#board').getBoundingClientRect()
          const footer = document.querySelector('#undo').getBoundingClientRect()
          const trays = [...document.querySelectorAll('.tray')].map((el) => el.getBoundingClientRect())
          return {
            scroll: document.documentElement.scrollWidth <= innerWidth,
            inside: trays.every(
              (t) =>
                t.left >= board.left - 1 &&
                t.right <= board.right + 1 &&
                t.top >= board.top - 1 &&
                t.bottom <= board.bottom + 1 &&
                t.bottom <= footer.top + 1,
            ),
            cols: getComputedStyle(document.querySelector('#board')).gridTemplateColumns.split(' ').length,
            rows: trays.length,
          }
        })
        assert.ok(check.scroll, `scroll ${width}x${height} L${id}`)
        assert.ok(check.inside, `layout ${width}x${height} L${id}`)
        assert.equal(check.cols, check.rows >= 7 ? 2 : 1)
      }
    }
    await page.setViewportSize({ width: 390, height: 844 })
    await goto(16)
    await page.evaluate(() => render(0, -1, ''))
    const centers = await page.evaluate(() => {
      const target = document.querySelector('.tray.target')
      const tray = target.getBoundingClientRect()
      return [...target.querySelectorAll('.slot:empty')].map((slot) => {
        const ring = getComputedStyle(slot, '::before')
        const base = getComputedStyle(slot).position === 'static' ? tray : slot.getBoundingClientRect()
        const t = new DOMMatrix(ring.transform)
        return [
          (base.x - tray.x + parseFloat(ring.left) + parseFloat(ring.width) / 2 + t.e) / tray.width,
          (base.y - tray.y + parseFloat(ring.top) + parseFloat(ring.height) / 2 + t.f) / tray.height,
        ]
      })
    })
    assert.equal(centers.length, 4)
    centers.forEach(([x, y], i) => {
      assert.ok(Math.abs(x - [212, 468, 722, 978][i] / 1200) < 0.004)
      assert.ok(Math.abs(y - 0.541) < 0.008)
    })
    console.log('layout / ring alignment OK')

    // 9. 七色选中与移动颜色一致
    await page.emulateMedia({ reducedMotion: 'reduce' })
    for (const id of [76, 100, 94]) {
      await goto(id)
      const colors = await page.evaluate(() => [...new Set(state.rows.join('').toLowerCase().split(''))])
      for (const color of colors) {
        const src = await page.evaluate((color) => {
          for (let i = 0; i < state.rows.length; i++) {
            if (state.rows[i].at(-1) !== color) continue
            for (let j = 0; j < state.rows.length; j++)
              if (EggEngine.apply(state, i, j)) return [i, j]
          }
          return null
        }, color)
        if (!src) continue
        const egg = page.locator('.tray').nth(src[0]).locator('img[data-piece]').last()
        const original = await egg.evaluate((el) => getComputedStyle(el).filter)
        await page.locator('.tray').nth(src[0]).click()
        const picked = page.locator('.tray').nth(src[0]).locator('.picked img[data-piece]').last()
        assert.equal(await picked.evaluate((el) => getComputedStyle(el).filter), original, 'selected ' + color)
        await page.locator('.tray').nth(src[1]).click()
        await page.waitForFunction(() => !busy)
        if (!(await page.isVisible('dialog'))) {
          const landed = page.locator('.tray').nth(src[1]).locator('img[data-piece].' + color).last()
          if (await landed.count())
            assert.equal(await landed.evaluate((el) => getComputedStyle(el).filter), original, 'moved ' + color)
          await page.click('#undo')
        } else {
          await page.evaluate(() => document.querySelector('#panel').close())
          await page.click('#reset')
        }
      }
    }
    console.log('seven-color consistency OK')

    // 10. 音效与新机关提示音
    const peaks = await page.evaluate(async () => {
      const cues = ['select', 'jump', 'land', 'blocked', 'merge', 'jar', 'reveal', 'thaw', 'unlock', 'chapter', 'win', 'music']
      return Promise.all(
        cues.map(async (cue) => {
          const ctx = new OfflineAudioContext(1, 44100 * 2, 44100)
          const voices = createVoices(ctx, ctx.destination)
          if (cue === 'music') {
            for (let step = 0; step < 8; step++) voices.music(step * 0.375, step)
          } else {
            voices[cue](0, 7)
          }
          const buffer = await ctx.startRendering()
          return buffer.getChannelData(0).reduce((m, v) => Math.max(m, Math.abs(v)), 0)
        }),
      )
    })
    for (const peak of peaks) assert.ok(peak > 0.001 && peak < 1)
    const sound = page.locator('#sound')
    await sound.click()
    assert.equal(await sound.getAttribute('aria-pressed'), 'true')
    await sound.click()
    assert.equal(await sound.getAttribute('aria-pressed'), 'false')
    console.log('sound OK')

    assert.deepEqual(errors, [])
    console.log('All feature checks passed')
  } finally {
    await browser.close()
  }
}
run().catch((error) => {
  console.error(error)
  process.exitCode = 1
})
