// Loaded by the web build only. No system actions or requests to another device.
function createBrowserControls(toast, installHelp) {
  'use strict';
  const $ = id => document.getElementById(id);
  const install = $('install');
  let installRequest;
  async function enableOffline() {
    if (window.isSecureContext && 'serviceWorker' in navigator) await navigator.serviceWorker.register('./sw.js');
  }
  enableOffline().catch(() => {
    // Storage may be blocked in an embedded tab. Keep the online app usable.
  });
  window.addEventListener('beforeinstallprompt', event => {
    event.preventDefault();
    installRequest = event;
  });
  window.addEventListener('appinstalled', () => {
    installRequest = null;
    install.hidden = true;
    toast('إشارة اتضاف للشاشة الرئيسية');
  });
  install.onclick = async () => {
    if (!installRequest) return installHelp();
    const request = installRequest;
    installRequest = null;
    try {
      await request.prompt();
      if ((await request.userChoice).outcome === 'accepted') install.hidden = true;
    } catch (_) { installHelp(); }
  };

  // Use the shared recognizer's binding slots and hold durations, not Android's outputs.
  const actions = {
    APP: ['تشغيل / إيقاف مؤقت','play'], LOCK: ['كتم / فتح الصوت','mute'],
    HOME: ['أول الصفحة','top'], BACK: ['رجوع ١٠ ثواني','rewind'], RECENTS: ['تقديم ١٠ ثواني','forward'],
    SCROLL: ['تمرير الصفحة','swipe'], STOP: ['إيقاف الكاميرا','stop']
  };
  function hint(action) {
    switch (action) {
      case 'LOUDER': case 'QUIETER': return ' صوت المشغّل هيتغيّر بالتدريج، من غير ما يغيّر مستوى صوت الجهاز.';
      case 'APP': return ' الحركة دي بتشغّل المقطع أو توقفه مؤقتًا. لو Chrome طلب، دوس زر التشغيل بإيدك أول مرة.';
      case 'LOCK': return ' ثبّت الحركة ثانيتين لكتم المشغّل أو فتح صوته تاني.';
      case 'MOVE': case 'TAP': return ' تقدر تضغط على أدوات المشغّل والتكبير وإيقاف الكاميرا بس.';
      case 'BACK': case 'RECENTS': return ' الحركة بتغيّر موضع التشغيل في المقطع الحالي.';
      case 'HOME': return ' الحركة بترجّعك لأعلى الصفحة.';
      default: return '';
    }
  }

  const media = $('media'), seek = $('seek'), volume = $('volume');
  let gain, sourceUrl, sample, previousLevel = Number(volume.value);
  const clock = time => `${Math.floor(time / 60)}:${String(Math.floor(time % 60)).padStart(2,'0')}`;
  const labelButton = (button, glyph, label) => {
    button.innerHTML = icon(glyph);
    button.title = label;
    button.setAttribute('aria-label',label);
  };
  function fill(input) {
    input.style.setProperty('--amount', `${100 * input.value / input.max}%`);
  }
  function setLevel(value) {
    volume.value = value;
    const level = Number(volume.value); // clamped by the range control
    if (level) previousLevel = level;
    // GainNode works even on mobile browsers that reserve element.volume for the OS.
    if (gain) gain.gain.setTargetAtTime(level / 100, gain.context.currentTime, .015);
    else media.volume = level / 100;
    fill(volume);
    $('level').textContent = `${level}%`;
    labelButton($('mute'), level ? (level > 40 ? 'LOUDER' : 'QUIETER') : 'mute', level ? 'كتم الصوت' : 'فتح الصوت');
    return `صوت المشغّل ${level}%`;
  }
  function mute() {
    return setLevel(Number(volume.value) ? 0 : previousLevel);
  }
  function jump(seconds) {
    if (!Number.isFinite(media.duration)) return 'المقطع لسه مش جاهز';
    media.currentTime = Math.max(0, Math.min(media.duration, seconds));
    return `موضع التشغيل ${clock(media.currentTime)}`;
  }
  function togglePlay() {
    if (!media.paused) {
      media.pause();
      return 'إيقاف مؤقت';
    }
    if (!sourceUrl) return 'اختار ملف صوت أو فيديو الأول';
    if (!gain && window.AudioContext) {
      let context;
      try {
        context = new AudioContext();
        const output = context.createGain();
        output.gain.value = Number(volume.value) / 100;
        context.createMediaElementSource(media).connect(output).connect(context.destination);
        gain = output;
        media.volume = 1;
      } catch (_) {
        // If Web Audio is unavailable, keep using the media element's own volume.
        context?.close();
      }
    }
    if (gain && gain.context.state === 'suspended') gain.context.resume().catch(() => {});
    media.play().catch(error => {
      if (error.name === 'NotAllowedError') toast('دوس زر التشغيل بإيدك مرة علشان Chrome يسمح بالصوت');
    });
    return 'تشغيل المقطع';
  }
  function showVideo(on) {
    media.hidden = !on;
    $('viewer').classList.toggle('has-video',on);
  }
  function load(blob) {
    media.pause();
    showVideo(false);
    if (sourceUrl) URL.revokeObjectURL(sourceUrl);
    sourceUrl = URL.createObjectURL(blob);
    $('trackName').textContent = blob.name || 'مقطع تجريبي';
    $('elapsed').textContent = '0:00';
    seek.value = 0;
    fill(seek);
    media.loop = blob === sample;
    media.src = sourceUrl;
  }
  media.onloadedmetadata = () => {
    showVideo(media.videoWidth > 0);
    seek.max = Number.isFinite(media.duration) && media.duration > 0 ? media.duration : 1;
  };
  media.ontimeupdate = () => {
    seek.value = media.currentTime;
    $('elapsed').textContent = clock(media.currentTime);
    fill(seek);
  };
  media.onplay = () => labelButton($('play'),'pause','إيقاف مؤقت');
  media.onpause = () => labelButton($('play'),'play','تشغيل');
  media.onerror = () => {
    toast('Chrome مش قادر يشغّل الملف. جرّب ملف صوت أو فيديو تاني.');
    if (sample && !media.loop) load(sample);
  };
  $('choose').onclick = () => $('file').click();
  $('file').onchange = () => {
    const file = $('file').files[0];
    $('file').value = '';
    if (!file) return;
    if (file.type && !/^(audio|video)\//.test(file.type)) return toast('اختار ملف صوت أو فيديو');
    load(file); // Blob URLs stay on this device. Never cache or upload a user's file.
  };
  $('play').onclick = () => { const message = togglePlay(); if (!sourceUrl) toast(message); };
  $('mute').onclick = mute;
  volume.oninput = () => setLevel(volume.value);
  seek.oninput = () => jump(Number(seek.value));
  setLevel(volume.value);
  // One full fetch keeps local seeking independent of HTTP range support when offline.
  fetch('./tones.mp3').then(response => {
    if (!response.ok) throw Error('Sample unavailable');
    return response.blob();
  }).then(blob => {
    sample = blob;
    if (!sourceUrl) load(blob);
  }).catch(() => { if (!sourceUrl) $('trackName').textContent = 'اختار ملف من جهازك'; });

  const cursor = $('cursor');
  let target;
  function clearPointer() {
    cursor.hidden = true;
    if (target) target.classList.remove('aimed');
    target = null;
  }
  function point(frame) {
    if (!frame.cursor) return clearPointer();
    const [u,v] = frame.cursor;
    const x = 8 + u * (innerWidth - 16), y = 8 + v * (innerHeight - 16);
    cursor.hidden = false;
    cursor.style.left = `${x}px`;
    cursor.style.top = `${y}px`;
    cursor.classList.toggle('pinching',frame.pose === 'PINCH');
    // Never synthesize taps on links, permissions, install, settings or file selection.
    const hit = document.elementFromPoint(x,y)?.closest('#play,#mute,#seek,#volume,#expand,#start');
    if (hit !== target) {
      target?.classList.remove('aimed');
      target = hit;
      target?.classList.add('aimed');
    }
    if (frame.action !== 'TAP') return;
    if (!target) return 'وجّه المؤشّر لزرّ في المشغّل';
    if (target === volume || target === seek) {
      const box = target.getBoundingClientRect();
      const value = (x - box.left) * target.max / box.width;
      return target === volume ? setLevel(value) : jump(value);
    }
    target.click();
    return 'تم الضغط';
  }
  function apply(frame) {
    const feedback = point(frame);
    switch (frame.action) {
      case 'LOUDER': return setLevel(Number(volume.value) + 10);
      case 'QUIETER': return setLevel(Number(volume.value) - 10);
      case 'APP': return togglePlay();
      case 'LOCK': return mute();
      case 'BACK': return jump(media.currentTime - 10);
      case 'RECENTS': return jump(media.currentTime + 10);
      case 'HOME':
        if (document.body.classList.contains('expanded')) $('expand').click();
        window.scrollTo({top:0, behavior:'smooth'});
        break;
      case 'SCROLL_UP': case 'SCROLL_DOWN':
        if (document.body.classList.contains('expanded')) return 'صغّر المعاينة للتمرير';
        window.scrollBy({top:innerHeight * (frame.action === 'SCROLL_UP' ? .65 : -.65), behavior:'smooth'});
        break;
    }
    return feedback;
  }
  return {actions, hint, apply, clearPointer, pause:() => media.pause()};
}
