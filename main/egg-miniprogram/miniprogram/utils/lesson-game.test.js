const test = require('node:test');
const assert = require('node:assert/strict');
const { createGame, dig, formatTime } = require('./lesson-game');

test('每局25格全遮盖、5颗不同位置的蛋、12次机会', () => {
  for (let i = 0; i < 100; i += 1) {
    const state = createGame();
    assert.equal(state.cells.length, 25);
    assert.equal(state.cells.filter((cell) => cell.egg).length, 5);
    assert.ok(state.cells.every((cell) => !cell.dug));
    assert.equal(state.remaining, 12);
    assert.equal(state.status, 'ready');
  }
  assert.notDeepEqual(createGame(() => 0).cells, createGame(() => 0.99).cells);
});

test('相邻数包含斜角和已挖出的蛋，零格不连锁，重复点击不扣机会', () => {
  let state = createGame(() => 0.99);
  state = dig(state, 0);
  state = dig(state, 5);
  assert.equal(state.cells[5].nearby, 2);
  assert.equal(state.cells[9].nearby, 2);
  assert.equal(state.cells[10].nearby, 0);
  state = dig(state, 10);
  assert.equal(state.cells.filter((cell) => cell.dug).length, 3);
  assert.equal(state.remaining, 9);
  assert.equal(dig(state, 10), state);
  assert.equal(dig(state, -1), state);
  assert.equal(dig(state, 25), state);
});

test('找齐成功、12次耗尽失败；最后一次找到第五颗优先成功，结束后禁止挖掘', () => {
  let won = createGame(() => 0.99);
  for (let i = 5; i < 12; i += 1) won = dig(won, i);
  for (let i = 0; i < 5; i += 1) won = dig(won, i);
  assert.equal(won.remaining, 0);
  assert.equal(won.status, 'won');
  assert.equal(dig(won, 24), won);
  let lost = createGame(() => 0.99);
  for (let i = 5; i < 17; i += 1) lost = dig(lost, i);
  assert.equal(lost.status, 'lost');
  assert.equal(lost.found, 0);
  assert.equal(dig(lost, 0), lost);
});

test('计时显示分钟和秒', () => {
  assert.equal(formatTime(0), '00:00');
  assert.equal(formatTime(61999), '01:01');
});
