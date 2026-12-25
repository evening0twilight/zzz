// Run with Node 18+ from any directory. No package install or network required.
import {mkdirSync, readFileSync, writeFileSync} from 'node:fs';
import {dirname, posix, resolve} from 'node:path';
import {fileURLToPath} from 'node:url';
import {gzipSync} from 'node:zlib';

const destination = process.argv[2];
if (!destination || !/\.html?$/i.test(destination)) {
  throw new Error('用法：node scripts/standalone.mjs <output.html>');
}
const web = fileURLToPath(new URL('../web/', import.meta.url));
if (resolve(destination).startsWith(web)) throw new Error('请把单文件输出到 web 目录以外。');
const bytes = path => readFileSync(resolve(web, path));
const text = path => bytes(path).toString('utf8');
const base64 = data => Buffer.from(data).toString('base64');
const asHTML = data => data.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;');

// Fail loudly if the asset loader changes, instead of producing a broken offline file.
function replaceOnce(source, marker, replacement) {
  const pieces = source.split(marker);
  if (pieces.length !== 2) throw new Error('预期一个资源载入点：' + marker);
  return pieces.join(replacement);
}

// Blob workers cannot resolve relative imports from file: URLs. Keep the original
// engine unchanged and supply its compressed WASM and trained data from memory.
const core = 'tesseract-core-simd-lstm';
const wasm = gzipSync(bytes('ocr/' + core + '.wasm'), {level: 9});
const model = bytes('ocr/chi_sim.traineddata.gz');
const runtime = `
function decodeBytes(s) {
  const binary = atob(s);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}
async function bootCore() {
  const wasm = new Blob([decodeBytes('${base64(wasm)}')]).stream();
  const decoded = wasm.pipeThrough(new DecompressionStream('gzip'));
  return TesseractCore({wasmBinary: new Uint8Array(await new Response(decoded).arrayBuffer())});
}
`;
let worker = text('ocr/worker.js');
worker = replaceOnce(worker, 'TesseractCore()', 'bootCore()');
worker = replaceOnce(worker, "fetch('./' + language + '.traineddata.gz')",
  "new Response(decodeBytes('" + base64(model) + "'))");
worker = replaceOnce(worker, "importScripts('./" + core + ".js');", text('ocr/' + core + '.js') + '\n' + runtime);

// Retain native module scope by pointing relative imports at embedded ES modules.
const modules = new Map();
function buildModule(path) {
  if (modules.has(path)) return modules.get(path);
  let source = text(path);
  if (path === 'ocr/index.js') {
    source = replaceOnce(source, "new URL('./worker.js', import.meta.url)", 'workerURL');
    source += `
const workerSource = JSON.parse(document.getElementById('ocr-source').textContent);
const workerURL = URL.createObjectURL(new Blob([workerSource], {type: 'text/javascript'}));
`;
  }
  source = source.replace(/(\b(?:from|import)\s*)["'](\.\.?\/[^"']+)["']/g, (_, start, name) => {
    const imported = buildModule(posix.join(posix.dirname(path), name));
    return start + '"data:text/javascript;base64,' + base64(imported) + '"';
  });
  modules.set(path, source);
  return source;
}

const notices = ['THIRD-PARTY.txt', 'LICENSE-Apache-2.0.txt'].map(name => text('ocr/' + name)).join('\n');
let html = text('index.html')
  .replace(/\b(src|href)="([\w./-]+\.svg)"/g, (_, attr, file) =>
    attr + '="data:image/svg+xml;base64,' + base64(bytes(file)) + '"');
html = replaceOnce(html, '<link rel="stylesheet" href="app.css">', '<style>\n' + text('app.css') + '\n</style>');
html = replaceOnce(html, '</main>', `<details style="margin:1rem 0;color:inherit">
<summary style="cursor:pointer">离线识别组件 · 第三方许可</summary>
<pre style="white-space:pre-wrap;overflow-wrap:anywhere;max-height:18rem;overflow:auto">${asHTML(notices)}</pre>
</details>\n</main>`);
const embeddedWorker = JSON.stringify(worker).replaceAll('<', '\\u003c');
const entry = buildModule('app.mjs').replace(/<\/script/gi, '<\\/script');
html = replaceOnce(html, '<script type="module" src="app.mjs"></script>',
  '<script type="application/json" id="ocr-source">' + embeddedWorker + '</script>\n' +
  '<script type="module">\n' + entry + '\n</script>');

mkdirSync(dirname(resolve(destination)), {recursive: true});
writeFileSync(destination, html);
console.log(`生成 ${destination}（${(Buffer.byteLength(html) / 1048576).toFixed(2)} MiB）`);
