const SIZE = 5;
const EGG_COUNT = 5;
const ATTEMPTS = 12;

function createGame(random = Math.random) {
  const positions = Array.from({ length: SIZE * SIZE }, (_, index) => index);
  for (let i = positions.length - 1; i > 0; i -= 1) {
    const j = Math.floor(random() * (i + 1));
    [positions[i], positions[j]] = [positions[j], positions[i]];
  }
  const eggs = new Set(positions.slice(0, EGG_COUNT));
  const cells = positions.map((_, index) => {
    const row = Math.floor(index / SIZE);
    const col = index % SIZE;
    let nearby = 0;
    for (let y = Math.max(0, row - 1); y <= Math.min(SIZE - 1, row + 1); y += 1) {
      for (let x = Math.max(0, col - 1); x <= Math.min(SIZE - 1, col + 1); x += 1) {
        if ((y !== row || x !== col) && eggs.has(y * SIZE + x)) nearby += 1;
      }
    }
    return { index, egg: eggs.has(index), nearby, dug: false };
  });
  return { cells, remaining: ATTEMPTS, found: 0, status: 'ready' };
}

function dig(game, index) {
  if (!Number.isInteger(index) || !game.cells[index] || game.cells[index].dug ||
      game.status === 'won' || game.status === 'lost') return game;
  const cells = game.cells.map((cell) => cell.index === index ? { ...cell, dug: true } : cell);
  const remaining = game.remaining - 1;
  const found = game.found + (cells[index].egg ? 1 : 0);
  const status = found === EGG_COUNT ? 'won' : remaining === 0 ? 'lost' : 'playing';
  return { cells, remaining, found, status };
}

function formatTime(milliseconds) {
  const seconds = Math.floor(milliseconds / 1000);
  return `${String(Math.floor(seconds / 60)).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')}`;
}

module.exports = { SIZE, EGG_COUNT, ATTEMPTS, createGame, dig, formatTime };
