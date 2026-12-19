'use strict'

const sparkle = new Image()
sparkle.src = 'star.svg'

// 玻璃罐中心锚点：所有飞星汇聚到同一个罐中心。
function jarAnchor(jar) {
  const rect = jar.getBoundingClientRect()
  return {
    x: rect.left + rect.width / 2,
    y: rect.top + rect.height / 2,
    size: rect.width * 0.4,
  }
}

// Each egg sends a spark along a quadratic curve to the same jar.
async function starlight(eggs, jar) {
  if (matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const canvas = document.createElement('canvas')
  canvas.className = 'flight'
  canvas.style.cssText =
    'position:fixed;inset:0;pointer-events:none;width:100%;height:100%'
  const ratio = Math.min(devicePixelRatio, 2)
  canvas.width = innerWidth * ratio
  canvas.height = innerHeight * ratio
  const ctx = canvas.getContext('2d')
  ctx.scale(ratio, ratio)
  const anchor = jarAnchor(jar)
  const size = anchor.size
  const targetX = anchor.x
  const targetY = anchor.y
  const paths = eggs.map((egg) => {
    const start = egg.getBoundingClientRect()
    const x = start.left + start.width * 0.52
    const y = start.top + start.height * 0.15
    const rise = Math.min(size * 3, y * 0.42)
    return (t) => [
      x + t * (targetX - x),
      y + t * t * (targetY - y) - 2 * t * (1 - t) * rise,
    ]
  })
  document.body.append(canvas)
  const begin = performance.now()
  await new Promise((resolve) => {
    function draw(now) {
      ctx.clearRect(0, 0, innerWidth, innerHeight)
      paths.forEach((point, i) => {
        const t = (now - begin - i * 45) / 680
        if (t < 0 || t > 1) return
        const [x, y] = point(t)
        const [tailX, tailY] = point(Math.max(0, t - 0.45))
        const gradient = ctx.createLinearGradient(tailX, tailY, x, y)
        gradient.addColorStop(0, '#fffcd300')
        gradient.addColorStop(1, '#ffffdd')
        ctx.shadowColor = '#ffa800'
        ctx.shadowBlur = 6 * ratio
        ctx.strokeStyle = gradient
        ctx.lineWidth = size * 0.1
        ctx.beginPath()
        ctx.moveTo(x, y)
        for (let k = 1; k <= 30; k++) {
          ctx.lineTo(...point(Math.max(0, t - k * 0.015)))
        }
        ctx.stroke()
        ctx.shadowBlur = 0
        ctx.fillStyle = '#fffceb'
        for (let k = 1; k <= 30 && t > k * 0.015; k++) {
          const [px, py] = point(t - k * 0.015)
          ctx.globalAlpha = 1 - k / 31
          const phase = k * 7 + i * 5
          ctx.fillRect(
            px + Math.sin(phase) * 6,
            py + Math.cos(phase) * 7,
            1.7,
            1.7,
          )
        }
        ctx.shadowBlur = 9 * ratio
        ctx.globalAlpha = 1
        if (sparkle.naturalWidth)
          ctx.drawImage(sparkle, x - size / 2, y - size / 2, size, size)
      })
      if (now - begin < 820) requestAnimationFrame(draw)
      else resolve()
    }
    requestAnimationFrame(draw)
  })
  canvas.remove()
}
