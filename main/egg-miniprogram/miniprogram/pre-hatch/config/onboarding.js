// 擦云选蛋配置：所有蛋坐标、蛋图、回应文案、音效与关键时长集中在此，便于运营微调。
// 坐标基于 1152×2048 画板比例，运行时按屏幕等比缩放。
const root = '/pre-hatch/assets/onboarding/';

// 六句"轻点蛋"的回应文案，与蛋一一对应。
const phrases = [
  '你刚刚那一下轻点，我会藏进蛋壳里，珍藏很久很久。',
  '不必等变得更好才来见我，此刻就值得被好好珍惜。',
  '大人也可以被哄。今天这句辛苦啦，让我先轻轻说给你听。',
  '如果今天没人站在你这边，我就把蛋壳挪一挪，腾出位置陪你。',
  '世界催你快点长大，我只惦记：今天有没有好好吃饭？',
  '累了就把今天分我一点吧，不催振作，只陪慢慢回血。'
];

// 六只蛋在画板上的相对位置（x/y 为 0-1 比例）。
const positions = [[.238, .493], [.724, .511], [.372, .615], [.799, .624], [.227, .762], [.771, .814]];

// 六只蛋各自的光晕配色（light 为主光，glow 为外发光）。
const palettes = [
  ['#FFE8C9', '#EFC79F'], ['#FFE1D8', '#E9B7AD'], ['#F1EFC9', '#D9D9A8'],
  ['#FFECD3', '#F0CBA8'], ['#FFE5D3', '#E7BFA9'], ['#F2D2AB', '#C89E79']
];

// 长按时围绕蛋飞出的星屑轨迹（相对蛋位置的比例偏移）。
const stars = [
  { x: 12, y: 24, dx: -24, dy: -30, color: '#FFE58C', start: .14 },
  { x: 80, y: 18, dx: 28, dy: -35, color: '#F5BACF', start: .195 },
  { x: 4, y: 55, dx: -34, dy: -8, color: '#BFE6DD', start: .25 },
  { x: 90, y: 48, dx: 35, dy: -12, color: '#D4CCFF', start: .305 },
  { x: 20, y: 80, dx: -20, dy: 20, color: '#F7C890', start: .36 },
  { x: 75, y: 84, dx: 24, dy: 22, color: '#BFE1FF', start: .415 },
  { x: 48, y: 5, dx: 2, dy: -42, color: '#FFF0B5', start: .47 }
];

module.exports = {
  assets: { pond: root + 'pond.jpg', clouds: root + 'clouds.png' },
  // 关键时长（ms）：light 为选中到跳转的过渡，seal 为盖章长按时长，egg 为长按选中时长。
  durations: { fade: 650, egg: 6000, seal: 2000, light: 180 },
  // inset 让不同蛋图在容器内有轻微视觉修正，避免长短不一看起来不齐。
  eggs: positions.map((position, id) => ({
    id,
    x: position[0],
    y: position[1],
    inset: [3, 2, 2, 0, -2, -9][id],
    phrase: phrases[id],
    image: root + 'egg-' + id + '.png',
    sound: root + 'response-' + id + '.wav',
    light: palettes[id][0],
    glow: palettes[id][1]
  })),
  stars
};
