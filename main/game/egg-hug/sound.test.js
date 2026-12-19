const test = require('node:test')
const assert = require('node:assert/strict')
const { clearStreak, createVoices, createMix } = require('./sound.js')

// Minimal mock AudioContext to exercise voice synthesis without Web Audio.
function mockContext() {
  const log = { notes: 0, buffers: 0, gains: 0 }
  const param = () => ({
    value: 0,
    setValueAtTime() {},
    linearRampToValueAtTime() {},
    exponentialRampToValueAtTime() {},
    setTargetAtTime() {},
  })
  const node = () => {
    const n = {
      connect(target) {
        return target || n
      },
      disconnect() {},
      start(t) {
        log.notes += t >= 0 ? 1 : 0
      },
      stop() {},
    }
    return n
  }
  return {
    log,
    sampleRate: 44100,
    currentTime: 0,
    destination: {},
    createGain() {
      log.gains++
      return { ...node(), gain: param() }
    },
    createOscillator() {
      return { ...node(), frequency: param() }
    },
    createBuffer(channels, length, rate) {
      log.buffers++
      const data = new Float32Array(length)
      for (let i = 0; i < length; i++) data[i] = Math.sin(i / 7)
      return { getChannelData: () => data }
    },
    createBufferSource() {
      return { ...node(), buffer: null }
    },
    createBiquadFilter() {
      return { ...node(), type: 'lowpass', frequency: { value: 0 } }
    },
    createDynamicsCompressor() {
      return {
        ...node(),
        threshold: { value: 0 },
        knee: { value: 0 },
        ratio: { value: 0 },
        attack: { value: 0 },
        release: { value: 0 },
      }
    },
  }
}

test('count only consecutive clears, including the current clear', () => {
  const a = ['pppp', 'bbgg', 'ggbb', '']
  const b = ['', 'bbgg', 'ggbb', '']
  const c = ['', 'bbgg', 'gg', 'bb']
  const d = ['', 'bb', '', 'bb']
  assert.equal(clearStreak([], a), 1)
  assert.equal(clearStreak([a], b), 2)
  assert.equal(clearStreak([a, b], c), 1)
  assert.equal(clearStreak([a, b, c], d), 2)
  assert.equal(clearStreak([a], b), 2)
})

test('clearStreak accepts state objects and clamps streak length', () => {
  const s = (rows) => ({ rows, ice: [], key: null })
  const history = [s(['pppp']), s(['ppp']), s(['pp'])]
  assert.equal(clearStreak(history, s(['p'])), 4)
  assert.equal(clearStreak([], s(['p'])), 1)
})

test('all voice cues and music schedule audible nodes across the eight-note scale', () => {
  const ctx = mockContext()
  const voices = createVoices(ctx, {})
  for (const cue of [
    'select',
    'jump',
    'land',
    'blocked',
    'merge',
    'jar',
    'reveal',
    'thaw',
    'unlock',
    'chapter',
    'win',
  ]) {
    const before = ctx.log.notes + ctx.log.buffers
    // Indexes beyond the scale must be clamped, not throw.
    for (const index of [0, 3, 7, 99, -2]) voices[cue](0, index)
    assert.ok(ctx.log.notes + ctx.log.buffers > before, cue)
  }
  for (let step = 0; step < 260; step++) voices.music(step * 0.375, step)
  assert.ok(ctx.log.notes > 100)
  assert.ok(ctx.log.buffers >= 1)
})

test('createMix builds the bus and limiter chain', () => {
  const ctx = mockContext()
  const out = createMix(ctx)
  assert.equal(typeof out.connect, 'function')
  assert.equal(ctx.log.gains, 1)
})
