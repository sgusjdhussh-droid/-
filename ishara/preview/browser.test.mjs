import assert from 'node:assert/strict';
import { once } from 'node:events';
import { after, before, test } from 'node:test';
import { chromium } from 'playwright-core';

let browser, server, url;
before(async () => {
  process.env.PORT = '0';
  ({server} = await import('./server.mjs'));
  if (!server.listening) await once(server,'listening');
  url = `http://127.0.0.1:${server.address().port}/`;
  browser = await chromium.launch(process.env.CHROME_BIN ? {executablePath:process.env.CHROME_BIN} : {channel:'chrome'});
});
after(async () => {
  await browser?.close();
  server?.close();
});
async function mobile(t, options = {}) {
  const page = await browser.newPage({viewport:{width:360,height:780},isMobile:true,hasTouch:true,...options});
  page.setDefaultTimeout(10000);
  const errors = [];
  page.on('pageerror',e => errors.push(e.message));
  page.on('request',request => {
    if (request.method() !== 'GET' || (/^https?:/.test(request.url()) && !request.url().startsWith(url))) {
      errors.push(request.url());
    }
  });
  t.after(async () => { await page.close(); assert.deepEqual(errors,[]); });
  return page;
}

test('installable web page, denied camera, demo and offline reload', async t => {
  const page = await mobile(t);
  await page.addInitScript(() => {
    navigator.mediaDevices.getUserMedia = async () => { throw new DOMException('Denied','NotAllowedError'); };
  });
  await page.goto(url);
  await page.waitForFunction(() => !!navigator.serviceWorker.controller);
  const cdp = await page.context().newCDPSession(page);
  assert.deepEqual((await cdp.send('Page.getAppManifest')).errors,[]);
  assert.deepEqual((await cdp.send('Page.getInstallabilityErrors')).installabilityErrors,[]);
  assert.equal(await page.locator('a[download]').count(),0);
  assert.equal(await page.locator('#install').isVisible(),true);
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth),360);
  await page.click('#start');
  await page.waitForSelector('#retry');
  assert.match(await page.textContent('#details'),/اسمح باستخدام الكاميرا/);
  await page.click('#accept');
  await page.click('[data-step="1"]');
  assert.match(await page.textContent('#exampleName'),/الإبهام لتحت/);
  assert.equal(await page.evaluate(async () => !!await caches.match('hand_landmarker.task')),false);
  await page.context().setOffline(true);
  await page.reload();
  await page.waitForFunction(() => document.getElementById('media').readyState >= 2);
  await page.click('#play');
  await page.waitForFunction(() => document.getElementById('media').currentTime > 0);
});

test('web actions stay in the player and stop with the session', async t => {
  const page = await mobile(t,{serviceWorkers:'block'});
  // Feed signals at the same boundary as the Kotlin gesture engine, with no physical camera.
  await page.route('**/trainer.mjs', route => route.fulfill({contentType:'text/javascript',body:`
    export function create(config,show) {
      window.emit = (pose,action,cursor) => show({pose,action,cursor,hands:[],width:640,height:480});
      return {open(){},configure(options){window.binding=options.bindings.UP},close(){window.closedCamera=true}};
    }`}));
  await page.goto(url);
  await page.waitForFunction(() => Number.isFinite(document.getElementById('media').duration));
  await page.click('#start');
  await page.waitForSelector('#viewer[data-mode=web]');
  const emit = (pose,action) => page.evaluate(pair => window.emit(...pair),[pose,action]);
  const tap = id => page.evaluate(id => {
    const rect = document.getElementById(id).getBoundingClientRect();
    window.emit('PINCH','TAP',[(rect.x+rect.width/2-8)/(innerWidth-16),(rect.y+rect.height/2-8)/(innerHeight-16)]);
  },id);
  await emit('UP','LOUDER');
  assert.equal(await page.inputValue('#volume'),'60');
  await emit('FIST','LOCK');
  assert.equal(await page.inputValue('#volume'),'0');
  await tap('mute');
  assert.equal(await page.inputValue('#volume'),'60');
  await tap('install');
  assert.equal(await page.isHidden('#backdrop'),true);
  assert.match(await page.textContent('#reading'),/وجّه المؤشّر/);
  await emit('V','APP');
  await page.waitForFunction(() => !document.getElementById('media').paused);
  await tap('play');
  assert.equal(await page.evaluate(() => document.getElementById('media').paused),true);
  await page.click('#quickList [data-pose="UP"]');
  await emit('DOWN','QUIETER');
  assert.equal(await page.inputValue('#volume'),'60'); // modal suspends controls
  await page.click('[data-command="BACK"]');
  assert.equal(await page.evaluate(() => window.binding),'BACK');
  await emit('BOTH','STOP');
  assert.equal(await page.evaluate(() => window.closedCamera),true);
  await emit('DOWN','QUIETER');
  assert.equal(await page.inputValue('#volume'),'60'); // stale frame
  await page.reload();
  assert.match(await page.textContent('#quickList [data-pose="UP"] strong'),/رجوع/);
});

test('bundled Android page keeps its own actions and does not load web controls', async t => {
  const page = await mobile(t);
  await page.addInitScript(() => {
    window.calls = [];
    window.IsharaPhone = {post:(...args) => window.calls.push(args)};
  });
  await page.goto(new URL('../app/src/main/assets/ui/index.html',import.meta.url).href);
  assert.equal(await page.isHidden('#install'),true);
  assert.equal(await page.isHidden('.player'),true);
  assert.match(await page.textContent('#quickList [data-pose="FIST"] strong'),/قفل الشاشة/);
  await page.click('#quickList [data-pose="V"]');
  await page.click('[data-command="APP"]');
  assert.deepEqual(await page.evaluate(() => window.calls.at(-1)),['assign','V','APP']);
});
