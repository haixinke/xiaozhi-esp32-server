'use strict'

// 历史可能保存旧版托数组或新版状态对象，统一取出 rows 后统计连续消除。
function clearStreak(history, board) {
  const rowsOf = (item) => (Array.isArray(item) ? item : item.rows)
  let streak = 1
  let remaining = rowsOf(board).join('').length
  for (let i = history.length - 1; i >= 0; i--) {
    const previous = rowsOf(history[i]).join('').length
    if (previous === remaining) break
    remaining = previous
    streak++
  }
  return streak
}

function createVoices(ctx, output) {
  // 八级音阶覆盖最多八组连续消除，避免音高或索引越界。
  const scale = [1, 9 / 8, 5 / 4, 3 / 2, 5 / 3, 2, 9 / 4, 5 / 2]
  const tone = (i) => scale[Math.min(Math.max(i, 0), scale.length - 1)]
  const noise = ctx.createBuffer(
    1,
    Math.ceil(ctx.sampleRate * 0.16),
    ctx.sampleRate,
  )
  const data = noise.getChannelData(0)
  for (let i = 0; i < data.length; i++) data[i] = Math.random() * 2 - 1

  function envelope(source, t, duration, volume, attack) {
    const amp = ctx.createGain()
    amp.gain.setValueAtTime(0, t)
    amp.gain.linearRampToValueAtTime(volume, t + attack)
    amp.gain.exponentialRampToValueAtTime(0.00001, t + duration)
    source.connect(amp).connect(output)
  }

  function note(
    t,
    frequency,
    duration,
    volume,
    end = frequency,
    attack = 0.006,
  ) {
    const osc = ctx.createOscillator()
    osc.frequency.setValueAtTime(frequency, t)
    osc.frequency.exponentialRampToValueAtTime(end, t + duration * 0.47)
    envelope(osc, t, duration, volume, attack)
    osc.start(t)
    osc.stop(t + duration)
  }

  function bell(t, f, v) {
    note(t, f, 1.35, v)
    note(t, f * 2.01, 0.52, v * 0.25)
    note(t, f * 3.98, 0.25, v * 0.09)
  }

  function wood(t, f, v) {
    note(t, f, 0.56, v)
    note(t, f * 3.96, 0.12, v * 0.23)
  }

  function pluck(t, f) {
    note(t, f, 1.45, 0.044)
    note(t, 2 * f, 0.8, 0.017)
    note(t, 3 * f, 0.36, 0.007)
  }

  // Eight bars in C major, with space between music-box phrases.
  const bass = [131, 110, 87, 98, 131, 110, 87, 98]
  const melody = [
    [659, 0, 784, 880, 0, 784, 0, 0],
    [523, 0, 0, 659, 0, 0, 0, 0],
    [440, 0, 523, 0, 659, 0, 784, 0],
    [587, 0, 0, 0, 0, 0, 0, 0],
    [784, 0, 1047, 0, 988, 880, 0, 0],
    [659, 0, 0, 523, 0, 659, 0, 0],
    [587, 0, 659, 784, 0, 880, 0, 0],
    [784, 0, 587, 0, 523, 0, 0, 0],
  ]
  return {
    select(t) {
      note(t, 350, 0.22, 0.13, 790)
      note(t, 700, 0.11, 0.027, 1580)
    },
    jump(t, i) {
      note(t, 420 * tone(i), 0.23, 0.066, 980 * tone(i), 0.033)
    },
    land(t, i) {
      const source = ctx.createBufferSource()
      source.buffer = noise
      const soft = ctx.createBiquadFilter()
      soft.type = 'lowpass'
      soft.frequency.value = 1450
      source.connect(soft)
      envelope(soft, t, 0.14, 0.09, 0.004)
      source.start(t)
      note(t, 245 * tone(i), 0.19, 0.12, 110 * tone(i))
      note(t + 0.025, 380 * tone(i), 0.16, 0.06, 520 * tone(i))
    },
    blocked(t) {
      note(t, 315, 0.24, 0.088, 174)
      note(t + 0.085, 215, 0.18, 0.047, 148)
    },
    merge(t, i) {
      const f = tone(i) * 228
      note(t, f, 0.3, 0.105, f * 0.72)
      note(t + 0.11, f * 0.86, 0.26, 0.11, f * 1.5)
      note(t + 0.22, f * 1.25, 0.27, 0.09, f * 2)
    },
    jar(t, i) {
      bell(t, 784 * tone(i), 0.078)
      bell(t + 0.095, 1176 * tone(i), 0.046)
    },
    reveal(t) {
      note(t, 620, 0.24, 0.07, 1240, 0.02)
      note(t + 0.11, 1040, 0.3, 0.05, 1560)
      bell(t + 0.2, 1318, 0.032)
    },
    thaw(t) {
      note(t, 1568, 0.26, 0.045, 988)
      note(t + 0.09, 1318, 0.3, 0.038, 784)
      bell(t + 0.18, 1047, 0.03)
    },
    unlock(t) {
      const thud = ctx.createBufferSource()
      thud.buffer = noise
      const low = ctx.createBiquadFilter()
      low.type = 'lowpass'
      low.frequency.value = 900
      thud.connect(low)
      envelope(low, t, 0.18, 0.08, 0.004)
      thud.start(t)
      note(t, 196, 0.2, 0.1, 130)
      bell(t + 0.12, 880, 0.05)
      bell(t + 0.22, 1318, 0.035)
    },
    chapter(t) {
      ;[659, 784, 988, 1318].forEach((f, i) =>
        bell(t + i * 0.09, f, 0.036),
      )
    },
    win(t) {
      ;[523, 659, 784, 1047, 1318, 1047].forEach((f, i) =>
        wood(t + i * 0.128, f, 0.09),
      )
      bell(t + 0.64, 784, 0.044)
    },
    music(t, step) {
      const bar = Math.floor(step / 8) % 8
      const beat = step % 8
      if (beat === 0 || beat === 4) pluck(t, bass[bar] * (beat === 0 ? 1 : 1.5))
      if (beat === 2 || beat === 6) wood(t, bass[bar] * 2, 0.022)
      const pitch = melody[bar][beat]
      if (pitch) bell(t, pitch, 0.021)
      if (step % 128 === 30) {
        note(t, 1780, 0.17, 0.012, 2650, 0.025)
        note(t + 0.19, 2330, 0.21, 0.011, 1720, 0.018)
      }
    },
  }
}

// Leave room for overlapping notes and soften peaks during fast taps.
function createMix(ctx) {
  const bus = ctx.createGain()
  bus.gain.value = 2.55
  const limiter = ctx.createDynamicsCompressor()
  limiter.threshold.value = -7
  limiter.knee.value = 4
  limiter.ratio.value = 12
  limiter.attack.value = 0.002
  limiter.release.value = 0.12
  bus.connect(limiter).connect(ctx.destination)
  return bus
}

function createGameSound() {
  let ctx, voices, output, timer
  let enabled = false

  function stop() {
    clearInterval(timer)
    voices = null
    if (!output) return
    const bus = output
    output = null
    bus.gain.setTargetAtTime(0, ctx.currentTime, 0.008)
    setTimeout(() => bus.disconnect(), 60)
  }

  function sync() {
    if (!enabled || document.hidden) return stop()
    if (voices) return
    ctx.resume().catch(() => {})
    output = createMix(ctx)
    voices = createVoices(ctx, output)
    let step = 0
    let next = ctx.currentTime + 0.35
    function schedule() {
      const now = ctx.currentTime
      if (next < now) next = now
      while (next < now + 0.9) {
        voices.music(next, step++)
        next += 0.375
      }
    }
    schedule()
    timer = setInterval(schedule, 250)
  }
  document.addEventListener('visibilitychange', sync)
  window.addEventListener('pagehide', stop)
  window.addEventListener('pageshow', sync)
  return {
    toggle() {
      const Audio = window.AudioContext || window.webkitAudioContext
      if (!Audio) return false
      try {
        ctx ??= new Audio()
        enabled = !enabled
        sync()
      } catch {
        enabled = false
        stop()
      }
      return enabled
    },
    play(name, index = 0, delay = 0) {
      if (!voices || !voices[name]) return
      voices[name](ctx.currentTime + delay, index)
    },
  }
}
if (typeof module !== 'undefined')
  module.exports = { clearStreak, createVoices, createMix }
