// Run with Playwright available on NODE_PATH: node qa/smoke.cjs
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const { pathToFileURL } = require('node:url')
const { resolve } = require('node:path')

async function run() {
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_PATH,
  })
  try {
    const page = await browser.newPage({
      viewport: { width: 390, height: 844 },
    })
    page.setDefaultTimeout(5000)
    const errors = []
    page.on('pageerror', (e) => errors.push(e.message))
    await page.coverage.startJSCoverage({ resetOnNavigation: false })
    await page.goto(pathToFileURL(resolve(__dirname, '../index.html')).href)
    const sound = page.locator('#sound')
    assert.equal(await sound.getAttribute('aria-pressed'), 'false')
    await sound.click()
    assert.equal(await sound.getAttribute('aria-pressed'), 'true')
    await sound.click()
    assert.equal(await sound.getAttribute('aria-pressed'), 'false')
    await sound.click()
    const peaks = await page.evaluate(async () => {
      const cues = [
        'select',
        'jump',
        'land',
        'blocked',
        'merge',
        'jar',
        'win',
        'music',
      ]
      return Promise.all(
        cues.map(async (cue) => {
          const ctx = new OfflineAudioContext(1, 44100 * 2, 44100)
          const voices = createVoices(ctx, ctx.destination)
          voices[cue](0, 0)
          const buffer = await ctx.startRendering()
          return buffer
            .getChannelData(0)
            .reduce((p, v) => Math.max(p, Math.abs(v)), 0)
        }),
      )
    })
    for (const peak of peaks) assert.ok(peak > 0.001 && peak < 1)
    const tray = page.locator('.tray')
    // Level seven exposes one movable egg of every color.
    await page.click('#level')
    await page.locator('#choices button').nth(6).click()
    for (const color of ['y', 'g', 'c', 'p', 'b']) {
      const egg = page.locator('.slot:last-child img.' + color)
      const filter = () => egg.evaluate((el) => getComputedStyle(el).filter)
      const original = await filter()
      await egg.locator('../..').click()
      assert.equal(await filter(), original, 'Selection changed ' + color)
      await page.click('.target')
      await page.waitForFunction(() => !busy)
      const landed = tray.last().locator('img.' + color)
      assert.equal(
        await landed.evaluate((el) => getComputedStyle(el).filter),
        original,
      )
      await page.click('#undo')
    }
    await page.click('#level')
    await page.click('#choices button')
    async function step() {
      await page.click('#hint')
      await page.click('.target')
      await page.waitForFunction(() => !busy)
    }
    for (const [width, height] of [
      [425, 756],
      [390, 844],
    ]) {
      await page.setViewportSize({ width, height })
      await tray.first().click()
      const centers = await page
        .locator('.target .slot:empty')
        .evaluateAll((slots) =>
          slots.map((slot) => {
            const tray = slot.parentElement.getBoundingClientRect()
            const ring = getComputedStyle(slot, '::before')
            const base =
              getComputedStyle(slot).position === 'static'
                ? tray
                : slot.getBoundingClientRect()
            const transform = new DOMMatrix(ring.transform)
            return [
              base.x -
                tray.x +
                parseFloat(ring.left) +
                parseFloat(ring.width) / 2 +
                transform.e,
              base.y -
                tray.y +
                parseFloat(ring.top) +
                parseFloat(ring.height) / 2 +
                transform.f,
            ].map((v, i) => v / (i ? tray.height : tray.width))
          }),
        )
      assert.equal(centers.length, 4)
      centers.forEach(([x, y], i) => {
        assert.ok(Math.abs(x - [212, 468, 722, 978][i] / 1200) < 0.003)
        assert.ok(Math.abs(y - 0.541) < 0.006)
      })
      await tray.first().click()
    }
    const stars = page.locator('#score .star')
    assert.equal(await stars.count(), 0)
    await step()
    // Highlighting a partially filled tray must leave its egg faces unchanged.
    const egg = await tray.first().locator('img').first().boundingBox()
    const face = () =>
      page.screenshot({
        clip: {
          x: egg.x + egg.width * 0.34,
          y: egg.y + egg.height * 0.3,
          width: egg.width * 0.36,
          height: egg.height * 0.38,
        },
      })
    const before = await face()
    await tray.nth(2).click()
    assert.ok(await tray.first().evaluate((el) => el.matches('.target')))
    assert.equal(
      await tray
        .first()
        .evaluate((el) => getComputedStyle(el, '::after').content),
      'none',
      'Do not draw a ring across the full tray',
    )
    const after = await face()
    const change = await page.evaluate(
      async (images) => {
        const pixels = await Promise.all(
          images.map(async (src) => {
            const img = new Image()
            img.src = 'data:image/png;base64,' + src
            await img.decode()
            const ctx = new OffscreenCanvas(img.width, img.height).getContext(
              '2d',
            )
            ctx.drawImage(img, 0, 0)
            return ctx.getImageData(0, 0, img.width, img.height).data
          }),
        )
        return pixels[0].reduce(
          (max, value, i) => Math.max(max, Math.abs(value - pixels[1][i])),
          0,
        )
      },
      [before, after].map((img) => img.toString('base64')),
    )
    // Allow one shade of rounding during browser compositing.
    assert.ok(change <= 1, 'Target glow covers the egg')
    await tray.nth(2).click()
    await step()
    assert.equal(await stars.count(), 1)
    assert.equal(await page.locator('.flight').count(), 0)
    assert.equal(await page.textContent('#score span'), '1 / 3')
    await page.click('#undo')
    assert.equal(await stars.count(), 0)
    assert.equal(await page.textContent('#score span'), '0 / 3')
    assert.equal(await page.locator('.tray img').count(), 12)
    await page.click('#reset')
    await page.click('#level')
    await page.click('#back')
    await page.click('#level')
    await page.click('#choices button')
    await tray.last().click()
    await tray.first().click()
    await tray.last().click()
    await page.waitForFunction(() => !busy)
    await page.click('#reset')
    await page.click('#level')
    await page.keyboard.press('Escape')
    await page.emulateMedia({ reducedMotion: 'reduce' })
    for (let i = 0; i < 10; i++) {
      if (i === 8) {
        await page.setViewportSize({ width: 320, height: 568 })
      }
      assert.equal(await page.textContent('#level'), '第 ' + (i + 1) + ' 关')
      const rows = await tray.evaluateAll((buttons) =>
        buttons.map((button) => button.getBoundingClientRect().toJSON()),
      )
      const footer = await page.locator('#hint').boundingBox()
      for (const [index, row] of rows.entries()) {
        assert.ok(row.width >= page.viewportSize().width * 0.48)
        assert.ok(row.bottom <= footer.y)
        if (index) assert.ok(row.y >= rows[index - 1].bottom - 1)
      }
      for (let n = 0; n < 30 && !(await page.isVisible('dialog')); n++)
        await step()
      assert.equal(await page.locator('.tray img').count(), 0)
      await page.click('#back')
    }
    assert.deepEqual(errors, [])
    const coverage = new Map()
    for (const file of await page.coverage.stopJSCoverage()) {
      if (!file.url.endsWith('.js')) continue
      const counts = coverage.get(file.url) ?? new Map()
      for (const fn of file.functions) {
        const { startOffset, count } = fn.ranges[0]
        counts.set(startOffset, count + (counts.get(startOffset) ?? 0))
      }
      coverage.set(file.url, counts)
    }
    for (const [url, counts] of coverage) {
      const used = [...counts.values()].filter(Boolean).length
      console.log(url.split('/').pop(), used, '/', counts.size, 'functions')
    }
  } finally {
    await browser.close()
  }
}
run().catch((error) => {
  console.error(error)
  process.exitCode = 1
})
