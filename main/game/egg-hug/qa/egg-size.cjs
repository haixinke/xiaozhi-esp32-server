// Compare visible silhouettes, excluding transparent image padding.
const { chromium } = require('playwright')
const assert = require('node:assert/strict')
const { pathToFileURL } = require('node:url')
const { resolve } = require('node:path')

async function run() {
  const browser = await chromium.launch({
    executablePath: process.env.CHROME_PATH,
    args: ['--allow-file-access-from-files'],
  })
  try {
    const page = await browser.newPage({ deviceScaleFactor: 2 })
    for (const review of [false, true]) {
      await page.goto(
        pathToFileURL(
          resolve(
            __dirname,
            review ? '../review-100/index.html' : '../index.html',
          ),
        ).href,
      )
      if (review) await page.selectOption('#jump', '100')
      else {
        await page.evaluate(() =>
          localStorage.setItem(
            'egg-hug-progress-v2',
            JSON.stringify({ version: 2, currentId: 100, cleared: [] }),
          ),
        )
        await page.reload()
      }
      for (const [width, height] of [
        [390, 844],
        [425, 756],
      ]) {
        await page.setViewportSize({ width, height })
        const sizes = await page.evaluate(async () =>
          Promise.all(
            [...'pbgycov', 'mystery'].map(async (c) => {
              const img = document.querySelector('.slot img.' + c)
              await img.decode()
              const { naturalWidth: w, naturalHeight: h } = img
              const ctx = new OffscreenCanvas(w, h).getContext('2d')
              ctx.drawImage(img, 0, 0)
              const data = ctx.getImageData(0, 0, w, h).data
              let left = w,
                right = 0,
                top = h,
                bottom = 0
              for (let i = 0; i < w * h; i++) {
                if (data[4 * i + 3] < 128) continue
                left = Math.min(left, i % w)
                right = Math.max(right, i % w)
                top = Math.min(top, Math.floor(i / w))
                bottom = Math.max(bottom, Math.floor(i / w))
              }
              const rect = img.getBoundingClientRect()
              const slot = img.parentElement.getBoundingClientRect()
              return [
                (rect.width * (right - left + 1)) / w,
                (rect.height * (bottom - top + 1)) / h,
                rect.left -
                  slot.left +
                  (rect.width * (left + right + 1)) / (2 * w),
                rect.bottom -
                  slot.bottom -
                  (rect.height * (h - bottom - 1)) / h,
              ]
            }),
          ),
        )
        console.log(
          review ? 'review' : 'game',
          width,
          sizes.map(([w, h]) => w.toFixed(1) + '×' + h.toFixed(1)).join(' '),
        )
        for (const i of [0, 1, 2, 3]) {
          const values = sizes.map((s) => s[i])
          assert.ok(
            Math.max(...values) - Math.min(...values) < 1,
            'Visible sizes and baselines must match within 1 CSS px',
          )
        }
      }
    }
  } finally {
    await browser.close()
  }
}
run().catch((e) => {
  console.error(e)
  process.exitCode = 1
})
