// Optional local Chrome edition. Run after npm run build. No host, service
// worker, network model downloads or APK needed; local camera policy still applies.
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { gzipSync } from 'node:zlib';
const asset = file => readFileSync(`build/site/${file}`);
const text = file => asset(file).toString('utf8');
const uri = (file,type) => `data:${type};base64,${asset(file).toString('base64')}`;
const art = Object.fromEntries(readdirSync('build/site/art').filter(f => f.endsWith('.webp') && f !== 'hand.webp')
  .map(file => [file.slice(0,-5),uri('art/'+file,'image/webp')]));
const css = [text('style.css'),text('browser.css')].join('\n').replace(/url\((\w+\.woff2)\)/g,(_,name)=>`url(${uri(name,'font/woff2')})`);
const browser = text('browser.js')
  .replace(/  let installRequest;[\s\S]*?  \/\/ Use the shared/, '  install.hidden = true;\n  // Use the shared')
  .replace('./tones.mp3',uri('tones.mp3','audio/mpeg'));
const app = text('app.js')
  .replaceAll('art/${id}.webp','${window.portableArt[id]}')
  .replaceAll('art/${pose}.webp','${window.portableArt[pose]}')
  .replace("import('./trainer.mjs')", "import(await window.portableURL('trainer.mjs'))")
  .replace('أول مرة هتحتاج إنترنت لتحميل ملفات التعرّف.', 'ملفات التعرّف موجودة جوّه الملف ده ومش محتاجة نت.')
  .replace('افتح رابط HTTPS في Chrome نفسه، مش جوّه متصفح تطبيق تاني.', 'المتصفح مانع الكاميرا للملف المحلي. تقدر تجرّب المشغّل والمحاكاة، أو تستخدم نسخة الموقع على HTTPS.')
  .replace('اتأكد إن الإنترنت شغّال أول مرة لتحميل ملفات التعرّف، وافتح الصفحة في إصدار حديث من Chrome.', 'افتح الملف في إصدار حديث من Chrome. لو الموبايل مانع الكاميرا للملفات المحلية، استخدم نسخة الموقع على HTTPS.');
const trainer = text('trainer.mjs')
  .replace("import { Trainer } from './gestures.mjs';", "const {Trainer} = await import(await window.portableURL('gestures.mjs'));")
  .replace("import { HandLandmarker, FilesetResolver } from './vision.mjs';", "const {HandLandmarker, FilesetResolver} = await import(await window.portableURL('vision.mjs'));")
  .replace('  const local = name => new URL(name, import.meta.url).href;', '')
  .replace("const files = await FilesetResolver.forVisionTasks(local('wasm'));", `const path = 'wasm/vision_wasm' + (await FilesetResolver.isSimdSupported() ? '' : '_nosimd') + '_internal';
    const files = {wasmLoaderPath: await window.portableURL(path+'.js'), wasmBinaryPath: await window.portableURL(path+'.wasm')};
    const modelAssetPath = await window.portableURL('hand_landmarker.task');`)
  .replace("modelAssetPath:local('hand_landmarker.task')",'modelAssetPath');
const payload = ['trainer.mjs','gestures.mjs','vision.mjs','hand_landmarker.task',...readdirSync('build/site/wasm').map(name=>'wasm/'+name)]
  .map(file => {
    const content = file === 'trainer.mjs' ? trainer : asset(file);
    return `<script type="application/octet-stream" id="bundle-${file}">${gzipSync(content,{level:8}).toString('base64')}</script>`;
  }).join('\n');
const loader = `window.portableArt = ${JSON.stringify(art)};
const urls = new Map();
window.portableURL = async name => {
  if (urls.has(name)) return urls.get(name);
  const node = document.getElementById('bundle-' + name);
  const binary = atob(node.textContent);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < bytes.length; i++) bytes[i] = binary.charCodeAt(i);
  const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip'));
  const content = await new Response(stream).blob();
  const type = name.endsWith('.wasm') ? 'application/wasm' : name.endsWith('.task') ? 'application/octet-stream' : 'text/javascript';
  const url = URL.createObjectURL(new Blob([content],{type}));
  urls.set(name,url);
  node.remove();
  return url;
};`;
const licenses = readdirSync('build/site/licenses').map(f => text('licenses/'+f)).join('\n\n');
const inline = [loader,text('icons.js'),browser,app].map(script => `<script>${script.replace(/<\/script/gi,'<\\/script')}</script>`).join('\n');
const html = text('index.html')
  .replace(/  <link rel="icon"[\s\S]*?<\/head>/, () => `  <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline' 'wasm-unsafe-eval' blob:; img-src data: blob:; media-src blob:; style-src 'unsafe-inline'; font-src data:; connect-src data: blob:; worker-src blob:; base-uri 'none'; form-action 'none'">
  <link rel="icon" href="${uri('art/mark.svg','image/svg+xml')}">
  <style>${css}</style>\n</head>`)
  .replace('src="art/mark.svg"',`src="${uri('art/mark.svg','image/svg+xml')}"`)
  .replace('src="art/hand.webp"',`src="${uri('art/hand.webp','image/webp')}"`)
  .replace('</body>',()=>`<script type="text/plain" id="licenses">${licenses}</script>\n${payload}\n${inline}\n</body>`);
writeFileSync('../Ishara.html',html);
console.log('Standalone page: ../Ishara.html');
