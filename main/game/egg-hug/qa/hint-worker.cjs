// 网页模式下，后台死局检查和手动提示共用同一个 Worker。
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const { resolve } = require('node:path')

async function run() {
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH })
  try {
    const page = await browser.newPage({
      viewport: { width: 390, height: 844 },
      reducedMotion: 'reduce',
    })
    page.setDefaultTimeout(5000)
    const origin = 'http://localhost'
    await page.context().route(origin + '/**', (route) => {
      const path = new URL(route.request().url()).pathname
      return route.fulfill({ path: resolve(__dirname, '..' + path) })
    })
    await page.addInitScript(() => {
      window.Worker = class extends Worker {
        constructor(...args) {
          super(...args)
          this.addEventListener('message', ({ data }) => {
            window.lastSearch = data.status
          })
        }
      }
    })
    await page.goto(origin + '/index.html')

    // 第 1 关第一步偏离参考解，等待真实搜索完成后再检查界面。
    const trays = page.locator('.tray')
    await trays.nth(1).click()
    await trays.nth(3).click()
    await page.waitForFunction(() => window.lastSearch === 'solved')
    assert.equal(await page.textContent('#message'), '点选蛋托，凑齐 4 颗同色蛋')
    assert.equal(await page.locator('.target').count(), 0)
    assert.equal(await page.evaluate(() => selected), -1)

    await page.click('#hint')
    await page.waitForSelector('.target')
    assert.equal(await page.evaluate(() => selected), 0)
    assert.equal(await page.getAttribute('.target', 'data-tray'), '1')

    // 第 2 关同样的操作后仍有合法移动，但搜索可以确认无解。
    await page.click('#level')
    await page.locator('.level-choice').nth(1).click()
    await trays.nth(1).click()
    await trays.nth(3).click()
    await page.waitForFunction(() => window.lastSearch === 'dead')
    assert.match(await page.textContent('#message'), /走不通/)
    console.log('background search / explicit hint / dead end OK')
  } finally {
    await browser.close()
  }
}

run().catch((error) => {
  console.error(error)
  process.exitCode = 1
})
