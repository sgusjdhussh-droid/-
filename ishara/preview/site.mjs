import { createHash } from 'node:crypto';
import { cpSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';

// Package just the static app. No APK, signing material, server code or user data.
const assets = '../app/src/main/assets';
const vision = 'node_modules/@mediapipe/tasks-vision';
const output = 'build/site';
const shell = [], runtime = [];
const hash = createHash('sha256');
rmSync(output, {recursive:true, force:true});
function copy(source, path, group = shell) {
  let data = readFileSync(source);
  if (path === 'index.html') {
    data = data.toString().replace('<!-- browser resources -->',`<link rel="manifest" href="app.webmanifest">
  <link rel="apple-touch-icon" href="icon-192.png">
  <link rel="stylesheet" href="browser.css">
  <script src="browser.js" defer></script>`);
  }
  mkdirSync(dirname(`${output}/${path}`), {recursive:true});
  writeFileSync(`${output}/${path}`,data);
  hash.update(path).update(data);
  group.push(path);
}
function copyFiles(from, prefix = '', group = shell) {
  for (const file of readdirSync(from, {withFileTypes:true})) {
    if (file.isFile() && !file.name.startsWith('.')) copy(`${from}/${file.name}`,prefix+file.name,group);
  }
}
copyFiles(`${assets}/ui`);
copyFiles(`${assets}/ui/art`,'art/');
copyFiles('public');
copy('trainer.mjs','trainer.mjs');
copy('build/js/gestures.mjs','gestures.mjs');
copy(`${vision}/vision_bundle.mjs`,'vision.mjs');
for (const name of ['mediapipe-LICENSE.txt','fluent-LICENSE.txt','TensorFlow-LICENSE.txt','OFL.txt']) {
  copy(`${assets}/${name}`,`licenses/${name}`);
}
// The first camera session loads only the WASM flavor the browser actually needs.
copyFiles(`${vision}/wasm`,'wasm/',runtime);
copy('../build/hand_landmarker.task','hand_landmarker.task',runtime);
const worker = readFileSync('sw.js','utf8');
const version = hash.update(worker).digest('hex').slice(0,16);
const header = `const version = '${version}', shell = ${JSON.stringify(shell)}, runtime = ${JSON.stringify(runtime)};`;
writeFileSync(`${output}/sw.js`,`${header}\n${worker}`);
console.log(`Ishara web app: ${output}/ (${version})`);

// Deploy-from-branch Pages cannot run npm or Kotlin. Mirror the same static files
// under an isolated scope. Leave the other documents in the repo untouched.
if (process.argv.includes('--pages')) {
  const destination = '../../docs/ishara';
  cpSync(output,destination,{recursive:true});
  console.log(`Pages site: ${destination}/`);
}
