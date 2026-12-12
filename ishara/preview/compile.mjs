import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { resolve } from 'node:path';

// The npm mirror is only a source of the data file. No Expo/RN code is run or shipped.
const model = readFileSync('node_modules/expo-vision-camera-v4-mediapipe/hand_landmarker.task');
if (createHash('sha256').update(model).digest('hex') !== 'fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1') {
  throw Error('Unexpected MediaPipe hand model');
}
mkdirSync('../build', { recursive: true });
writeFileSync('../build/hand_landmarker.task',model);
const lib = resolve('node_modules/kotlin-compiler/lib');
const compiler = ['-Xmx1g','-cp',`${lib}/*`,'org.jetbrains.kotlin.cli.js.K2JSCompiler',
  '-libraries',`${lib}/kotlin-stdlib-js.klib`,'-ir-output-name','gestures'];
execFileSync('java',[...compiler,'-Xir-produce-klib-file','-ir-output-dir',resolve('build/lib'),
  'Browser.kt','../app/src/main/java/app/ishara/Gestures.kt'],{stdio:'inherit'});
execFileSync('java',[...compiler,'-Xir-produce-js','-Xir-dce','-module-kind','es','-ir-output-dir',resolve('build/js'),
  `-Xinclude=${resolve('build/lib/gestures.klib')}`],{stdio:'inherit'});
