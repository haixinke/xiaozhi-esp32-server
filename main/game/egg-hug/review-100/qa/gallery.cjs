// Run with Playwright available on NODE_PATH.
const { chromium } = require('playwright')
const { pathToFileURL } = require('node:url')
const { resolve } = require('node:path')
const assert = require('node:assert/strict')
const fs = require('node:fs')
async function run() {
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_PATH,
  })
  try {
    const p = await browser.newPage()
    const errors = []
    p.on('pageerror', (e) => errors.push(e.message))
    p.on('requestfailed', (r) => errors.push(r.url()))
    await p.goto(pathToFileURL(resolve(__dirname, '../index.html')).href)
    for (const [width, height] of [
      [320, 568],
      [390, 844],
      [1366, 900],
    ]) {
      await p.setViewportSize({ width, height })
      for (const id of [11, 16, 21, 41, 46, 61, 76, 81, 94, 100]) {
        await p.selectOption('#jump', String(id))
        assert.equal(
          await p.evaluate(async () => {
            await Promise.all([...document.images].map((img) => img.decode()))
            const rect = document
              .querySelector('#board')
              .getBoundingClientRect()
            return (
              document.documentElement.scrollWidth <= innerWidth &&
              [...document.querySelectorAll('.tray')].every((el) => {
                const box = el.getBoundingClientRect()
                return (
                  box.top >= rect.top - 1 &&
                  box.bottom <= rect.bottom + 1 &&
                  box.left >= rect.left - 1 &&
                  box.right <= rect.right + 1
                )
              })
            )
          }),
          true,
          width + ' / ' + id,
        )
      }
    }
    const count = await p.evaluate(() => {
      let count = 0
      for (const l of candidates) {
        openLevel(l.id)
        for (let n = 1; n <= l.solution.length; n++) {
          draw(n)
          count++
        }
        if (document.querySelector('#board img'))
          throw Error('Pieces left in ' + l.id)
      }
      return count
    })
    await p.click('#prev')
    await p.click('#next')
    await p.click('#reset')
    await p.selectOption('#asset', 'ice')
    await p.selectOption('#status', { label: '需调整' })
    await p.fill('#note', '验收测试')
    await p.reload()
    await p.selectOption('#asset', 'ice')
    assert.equal(await p.inputValue('#note'), '验收测试')
    const [file] = await Promise.all([
      p.waitForEvent('download'),
      p.click('#export'),
    ])
    const json = JSON.parse(fs.readFileSync(await file.path(), 'utf8'))
    assert.equal(json.find((x) => x.key === 'ice').status, '需调整')
    assert.equal(json.length, 15)
    assert.deepEqual(errors, [])
    console.log(
      'QA passed:',
      count,
      'moves, 90 layouts, 3 viewport sizes, local notes and export',
    )
  } finally {
    await browser.close()
  }
}
run().catch((e) => {
  console.error(e)
  process.exitCode = 1
})
