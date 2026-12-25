// A single in-memory OCR engine per tab. Only pixel copies go to the local Worker.
let worker;
let nextId = 0;
const pending = new Map();

export function dispose(reason = new Error('已停止识别')) {
  worker?.terminate();
  worker = undefined;
  for (const job of pending.values()) job.reject(reason);
  pending.clear();
}

function start() {
  const engine = new Worker(new URL('./worker.js', import.meta.url));
  engine.onerror = () => {
    if (worker === engine) dispose(new Error('识别引擎启动失败，请检查 OCR 文件与服务器配置'));
  };
  engine.onmessage = ({data: {id, progress, result, error}}) => {
    const job = pending.get(id);
    if (!job) return;
    if (error) return dispose(new Error(error));
    if (result) {
      pending.delete(id);
      job.resolve(result);
    }
    job.onProgress?.(progress);
  };
  return engine;
}

export async function recognize({valuation, cost, clues, price, early, round, step, leader}, onProgress) {
  const crops = [valuation, cost, clues, price, early, round, step, leader].map((canvas, i) => {
    if (i > 2 && !canvas) return null;
    if (!canvas?.width || !canvas.height) throw new Error('识别区域为空，请重新框选');
    return canvas.getContext('2d', {willReadFrequently: true}).getImageData(0, 0, canvas.width, canvas.height);
  });
  const id = ++nextId;
  onProgress?.(0);
  worker ??= start();
  return new Promise((resolve, reject) => {
    pending.set(id, {resolve, reject, onProgress});
    try {
      worker.postMessage({id, crops}, crops.filter(Boolean).map(image => image.data.buffer));
    } catch (error) {
      pending.delete(id);
      reject(error);
    }
  });
}
