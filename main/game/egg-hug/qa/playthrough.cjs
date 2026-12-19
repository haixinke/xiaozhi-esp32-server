// 真实浏览器按参考解法从第 1 关连续通关到第 100 关。
// 运行：NODE_PATH=<playwright> CHROME_PATH=<chrome> node qa/playthrough.cjs
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const { pathToFileURL } = require('node:url')
const { resolve } = require('node:path')

async function run() {
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_PATH,
  })
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } })
    page.setDefaultTimeout(15000)
    const errors = []
    page.on('pageerror', (e) => errors.push('pageerror: ' + e.message))
    page.on('console', (m) => {
      if (m.type() === 'error') errors.push('console: ' + m.text())
    })
    await page.emulateMedia({ reducedMotion: 'reduce' })
    await page.goto(pathToFileURL(resolve(__dirname, '../index.html')).href)
    await page.evaluate(() => localStorage.clear())
    await page.reload()
    await page.waitForTimeout(150)

    let moves = 0
    for (let id = 1; id <= 100; id++) {
      assert.equal(await page.textContent('#level'), '第 ' + id + ' 关')
      const solution = await page.evaluate(() => level.solution)
      for (const [from, to] of solution) {
        await page.locator('.tray').nth(from).click()
        await page.locator('.tray').nth(to).click()
        await page.waitForFunction(() => !busy)
        moves++
        if (await page.isVisible('dialog')) break
      }
      assert.ok(await page.isVisible('dialog'), 'missing win dialog at ' + id)
      assert.ok(
        (await page.textContent('h2')).includes('第 ' + id + ' 关完成'),
        'wrong win title at ' + id,
      )
      assert.equal(await page.locator('.tray img[data-piece]').count(), 0)
      if (id === 20) assert.ok((await page.textContent('#chapter-info')).includes('森林小屋'))
      if (id === 100) {
        assert.ok((await page.textContent('#chapter-info')).includes('全部 100 关完成'))
        break
      }
      await page.click('#back')
      await page.waitForTimeout(30)
    }
    const saved = await page.evaluate(() =>
      JSON.parse(localStorage.getItem('egg-hug-progress-v2')),
    )
    assert.equal(saved.cleared.length, 100)
    assert.equal(saved.currentId, 100)
    assert.deepEqual(errors, [])
    console.log('Played 100 levels by real clicks:', moves, 'moves, all cleared')
  } finally {
    await browser.close()
  }
}
run().catch((error) => {
  console.error(error)
  process.exitCode = 1
})
