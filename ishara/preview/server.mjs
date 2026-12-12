import { createServer } from 'node:http';
import { createReadStream, existsSync, readdirSync, statSync } from 'node:fs';
import { extname } from 'node:path';
import { createGzip } from 'node:zlib';

// Only files in the prepared static site, plus the optional direct Android download.
const root = 'build/site';
const files = new Map([['/',`${root}/index.html`]]);
for (const path of readdirSync(root,{recursive:true})) {
  const file = `${root}/${path}`;
  if (statSync(file).isFile()) files.set(`/${path.replaceAll('\\','/')}`,file);
}
const apk = ['../../apk/Ishara-1.0.apk','../app/build/outputs/apk/debug/app-debug.apk'].find(f => existsSync(f));
if (apk) files.set('/Ishara.apk',apk);
const mime = {'.mjs':'text/javascript','.js':'text/javascript','.html':'text/html; charset=utf-8','.css':'text/css',
  '.svg':'image/svg+xml','.woff2':'font/woff2','.webp':'image/webp','.wasm':'application/wasm','.png':'image/png',
  '.webmanifest':'application/manifest+json','.mp3':'audio/mpeg','.txt':'text/plain; charset=utf-8',
  '.apk':'application/vnd.android.package-archive'};
const port = Number(process.env.PORT || 4173);
export const server = createServer((req,res) => {
  const file = files.get(req.url.split('?')[0]);
  if (!['GET','HEAD'].includes(req.method) || !file || !existsSync(file)) {
    res.writeHead(404,{'Content-Type':'text/plain; charset=utf-8'});
    return res.end('Not found');
  }
  const ext = extname(file);
  res.setHeader('X-Content-Type-Options','nosniff');
  res.setHeader('Content-Type',mime[ext] || 'application/octet-stream');
  res.setHeader('Cache-Control','no-cache');
  if (file === apk) res.setHeader('Content-Disposition','attachment; filename="Ishara-1.0.apk"');
  const compressible = ['.wasm','.js','.mjs','.html','.css'].includes(ext);
  if (compressible) res.setHeader('Vary','Accept-Encoding');
  const gzip = compressible && /\bgzip\b/.test(req.headers['accept-encoding'] || '');
  if (gzip) res.setHeader('Content-Encoding','gzip');
  else res.setHeader('Content-Length',statSync(file).size);
  if (req.method === 'HEAD') return res.end();
  const stream = createReadStream(file).on('error',()=>res.destroy());
  if (gzip) stream.pipe(createGzip({level:4})).pipe(res);
  else stream.pipe(res);
});
server.listen(port,'0.0.0.0',()=>console.log(`Ishara web app listening on ${server.address().port}`));
