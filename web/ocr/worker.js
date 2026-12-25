/* global TesseractCore */
importScripts('./tesseract-core-simd-lstm.js');

async function readModel(language) {
  const response = await fetch('./' + language + '.traineddata.gz');
  if (!response.ok) throw new Error('缺少本地识别模型：' + language);
  const bytes = new Uint8Array(await response.arrayBuffer());
  // Some static hosts label .gz with Content-Encoding, others return raw gzip bytes.
  if (bytes[0] !== 31 || bytes[1] !== 139) return bytes;
  const decoded = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip'));
  return new Uint8Array(await new Response(decoded).arrayBuffer());
}

async function initialize() {
  const [core, zh] = await Promise.all([TesseractCore(), readModel('chi_sim')]);
  const path = 'chi_sim.traineddata';
  core.FS.writeFile(path, zh);
  const chinese = new core.TessBaseAPI();
  if (chinese.Init(null, 'chi_sim', 1) !== 0) throw new Error('无法初始化中文模型');
  core.FS.unlink(path);
  chinese.SetVariable('tessedit_pageseg_mode', '6'); // single text block
  return {core, chinese};
}

function prepare(image, index, count, width, channel = 'gray') {
  const input = new OffscreenCanvas(image.width, image.height);
  input.getContext('2d').putImageData(image, 0, 0);
  const top = Math.round(index * image.height / count);
  // Each card's button, price and bid history sit below the clue itself.
  let fraction = 1;
  if (count === 3) {
    // Some captures have the text centered vertically. Expand only on empty headers.
    let headerInk = 0;
    const end = Math.min(image.height, top + Math.round(image.height * 0.085));
    for (let i = top * image.width * 4; i < end * image.width * 4; i += 4) {
      if (image.data[i] > 165) headerInk++;
    }
    fraction = headerInk > 0.01 * image.width * (end - top) ? 0.4 : 0.67;
  }
  const bottom = Math.round((index + fraction) * image.height / count);
  const height = Math.min(960, Math.max(1, Math.round(width * (bottom - top) / image.width)));
  const scaled = new OffscreenCanvas(width, height);
  const ctx = scaled.getContext('2d');
  ctx.imageSmoothingQuality = 'high';
  ctx.drawImage(input, 0, top, image.width, bottom - top, 0, 0, width, height);
  const pixels = ctx.getImageData(0, 0, width, height).data;
  const grays = new Uint8Array(width * height);
  let sum = 0;
  for (let i = 0; i < grays.length; i++) {
    const j = 4 * i;
    const r = pixels[j], g = pixels[j + 1], b = pixels[j + 2];
    const gray = (r * 77 + g * 150 + b * 29) >> 8;
    // Saturated rarity labels can be as dark as the card when rendered as grayscale.
    const intensity = channel === 'color' ? Math.max(r, g, b) : gray;
    grays[i] = channel === 'gray' ? gray : Math.min(255, Math.max(0, (intensity - 145) * 2 + 128));
    sum += grays[i];
  }
  const invert = sum < grays.length * 128;
  const padded = new Uint8ClampedArray((width + 32) * (height + 32)).fill(255);
  for (let row = 0; row < height; row++) {
    if (count > 1) {
      let ink = 0;
      for (let col = 0; col < width; col++) {
        if ((grays[row * width + col] > 127) === invert) ink++;
      }
      if (ink < width * 0.008 || ink > width * 0.88) continue;
    }
    for (let col = 0; col < width; col++) {
      if (count === 3 && fraction < 0.5 && row > 0.8 * height && col > 0.65 * width) continue;
      const gray = grays[row * width + col];
      padded[(row + 16) * (width + 32) + col + 16] = ((invert ? 255 - gray : gray) - 128) * 1.6 + 128;
    }
  }
  return {width: width + 32, height: height + 32, data: padded};
}

function read({core, chinese: api}, {data, width, height}) {
  const ptr = core._malloc(data.byteLength);
  try {
    core.HEAPU8.set(data, ptr);
    api.SetImage(ptr, width, height, 1, width);
    api.SetSourceResolution(200);
    return api.GetUTF8Text().normalize('NFKC').replace(/\s+/gu, '');
  } finally {
    api.Clear();
    core._free(ptr);
  }
}

// Ignore the decorative coin glyph and title, but never invent a digit or
// accept a partial group. A missing cost is different from an observed zero.
const number = String.raw`(?:\d{1,3}(?:[,.]\d{3})+|\d+)(?:\.\d+万|万)?`;
const range = new RegExp('^(' + number + ')[~〜—–-](' + number + ')$');
const single = new RegExp('^' + number + '$');
const stripPrefix = raw => raw.replace(/^(?:参考估值|本局投入)?[:¥￥|]?[^0-9.,?~-]{0,3}/u, '');
const normalizeAmount = text => text.includes('万') ? text : text.replaceAll('.', ',');
function amount(engine, image, field) {
  const raw = read(engine, prepare(image, 0, 1, 528));
  // The first-price box can overlap a clue when the user hasn't entered bidding.
  if (field === 'price') {
    if (single.test(raw)) return normalizeAmount(raw);
    // The highlighted leader's panel has a gold rim. Read the inner strip
    // separately if that edge leaked into the text block.
    const source = new OffscreenCanvas(image.width, image.height);
    const ctx = source.getContext('2d');
    ctx.putImageData(image, 0, 0);
    const dy = Math.round(image.height * 0.12);
    const inset = ctx.getImageData(0, dy, image.width, image.height - 2 * dy);
    const retry = read(engine, prepare(inset, 0, 1, 402));
    return single.test(retry) ? normalizeAmount(retry) : '';
  }
  let stripped = stripPrefix(raw);
  const pattern = field === 'valuation' ? range : single;
  if (field !== 'early' && !pattern.test(stripped)) {
    // Tiny separators can be smeared into a semicolon or a double comma.
    // Retry at another scale instead of silently dropping punctuation.
    stripped = stripPrefix(read(engine, prepare(image, 0, 1, 464)));
  }
  if (field === 'early' && !single.test(stripped)) {
    // Contrast on the disabled button is particularly low.
    const retry = read(engine, prepare(image, 0, 1, 270, 'contrast'));
    return /^[^0-9.,?~-]{0,3}0$/u.test(retry) ? '0' : '';
  }
  return pattern.test(stripped) ? normalizeAmount(stripped) : '';
}

// Normalize only context-specific confusions of the small bold Chinese font.
// Numeric values and grade letters are left as seen by OCR.
function cleanClue(raw) {
  return raw
    .replace(/^.机显示/u, '随机显示')
    .replace(/.示所选品.全部/u, '显示所选品类全部')
    .replace(/占格.多.品/u, '占格最多藏品')
    .replace(/所有人?([ASZCB])仅藏品/u, '所有$1级藏品')
    .replace(/价值为\?\d$/u, '价值为?')
    .replace(/的.廓/u, '的轮廓')
    .replace(/^随.示(?=\d)/u, '随机显示')
    .replace(/^随机.?示(?=\d)/u, '随机显示')
    .replace(/^(?:.机|随.)选择/u, '随机选择')
    .replace(/^所有人([A-Z])级/u, '所有$1级')
    .replace(/(件|级|格的|最多|全部|类)[\u4e00-\u9fff]?品(?=的|[,.、。]|其|$)/gu, '$1藏品')
    .replace(/总占格.为/u, '总占格数为')
    .replace(/占格.好为/u, '占格恰好为')
    .replace(/轮[\u4e00-\u9fff]?(?=和品|[、,。.]|$)/gu, '轮廓')
    .replace(/战术.备/u, '战术装备')
    .replace(/平.单件价值/u, '平均单件价值')
    .replace(/和和/gu, '和')
    .replace(/([0-9])\.(?=\d{3}(?:[。,.]|$))/gu, '$1,')
    .replace(/[。,.]+$/u, '');
}

// The purple A is sometimes read as 人 in low-resolution captures. Only
// resolve that particular ambiguity if the colored label itself is visible.
function purpleLabel(image, index) {
  const cardHeight = image.height / 3;
  const top = Math.floor(index * cardHeight);
  let purple = 0;
  for (let y = top; y < top + cardHeight * 0.25; y++) {
    for (let x = Math.round(image.width * 0.1); x < image.width * 0.24; x++) {
      const k = 4 * (y * image.width + x);
      const r = image.data[k], g = image.data[k + 1], b = image.data[k + 2];
      if (r > g + 30 && b > g + 30 && b > 125) purple++;
    }
  }
  return purple > image.width * cardHeight * 0.0007;
}

function card(engine, image, index) {
  const scan = channel => cleanClue(read(engine, prepare(image, index, 3, 580, channel)));
  const text = scan('gray');
  const unclearGrade = /所有.{1,2}级/u.test(text) && !/[A-Z]级/u.test(text);
  const unclearScope = /占.{1,3}好为|.格的.{1,3}.其平均单件/u.test(text) && !text.includes('占格');
  if (unclearGrade || unclearScope || !/品|藏|示|级|轮廓|格|价值|完整信息/u.test(text)) {
    const retry = scan('color') || text;
    if (unclearGrade && purpleLabel(image, index)) {
      return retry.replace(/^所有人级/u, '所有A级');
    }
    return retry;
  }
  if (/价值为\d$/u.test(text)) {
    const retry = scan('color');
    if (retry.endsWith('?')) return retry;
  }
  if (text.endsWith('的') || text.endsWith('全部藏品')) return scan('contrast') || text;
  return text;
}

function roundNumber(engine, image) {
  for (const channel of ['gray', 'contrast']) {
    const label = read(engine, prepare(image, 0, 1, 212, channel));
    const match = label.match(/^第?([1-4])(?:回合)?$/u);
    if (match) return Number(match[1]);
  }
  return null;
}

let loaded;
self.onmessage = async ({data: {id, crops: [value, cost, clues, price, early, round, step, leader]}}) => {
  const progress = value => self.postMessage({id, progress: value});
  try {
    loaded ??= initialize();
    const engine = await loaded;
    progress(0.15);
    const result = {valuation: amount(engine, value, 'valuation'), cost: '', clues: []};
    progress(0.3);
    result.cost = amount(engine, cost, 'cost');
    if (price) result.price = amount(engine, price, 'price');
    if (early) result.early = result.price ? '' : amount(engine, early, 'early');
    if (round) result.round = roundNumber(engine, round);
    if (step) {
      for(const channel of ['contrast','color']) {
        const rawStep=read(engine,prepare(step,0,1,335,channel));
        const match=rawStep.match(/^[,|]?[+＋](\d{1,3}[,.]\d{3})[,|]?$/);
        if(match) { result.step=match[1].replace('.',','); break }
      }
    }
    if (leader) {
      const label=read(engine,prepare(leader,0,1,335,'gray'));
      result.leading=label.includes('领先');
    }
    progress(0.45);
    for (let i = 0; i < 3; i++) {
      result.clues.push(result.price ? '' : card(engine, clues, i));
      progress(0.6 + i * 0.15);
    }
    self.postMessage({id, result, progress: 1});
  } catch (error) {
    self.postMessage({id, error: String(error.message || error)});
  }
};
