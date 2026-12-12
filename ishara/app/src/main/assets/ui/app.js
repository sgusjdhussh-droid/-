(() => {
  'use strict';
  const $ = id => document.getElementById(id);
  const all = selector => Array.from(document.querySelectorAll(selector));
  const phone = window.IsharaPhone;
  document.body.classList.toggle('native', !!phone);
  all('[data-icon]').forEach(i => { i.innerHTML = icon(i.dataset.icon); });

  const actions = {
    LOUDER: ['رفع الصوت', 'LOUDER'], QUIETER: ['خفض الصوت', 'QUIETER'],
    APP: ['فتح تطبيق', 'APP'], LOCK: ['قفل الشاشة', 'LOCK'], HOME: ['الشاشة الرئيسية', 'home'],
    BACK: ['رجوع', 'BACK'], RECENTS: ['آخر التطبيقات', 'RECENTS'], OFF: ['بدون أمر', 'OFF'],
    MOVE: ['تحريك المؤشّر', 'pointer'], TAP: ['الضغط بالمؤشّر', 'tap'], SCROLL: ['تمرير الشاشة', 'swipe'],
    STOP: ['إنهاء الجلسة', 'stop'], SCROLL_UP: ['سحب لفوق', 'swipe'], SCROLL_DOWN: ['سحب لتحت', 'swipe']
  };
  // gesture description, default command, tile color, positioning guide
  const poses = {
    UP: ['الإبهام لفوق', 'LOUDER', '#efeaff', 'اقفل أربع صوابع وارفع الإبهام لفوق.'],
    DOWN: ['الإبهام لتحت', 'QUIETER', '#e6f2ff', 'اقفل أربع صوابع ووجّه الإبهام لتحت.'],
    V: ['علامة النصر', 'APP', '#e4f8f2', 'افرد السبابة والوسطى على شكل حرف V واقفل باقي صوابعك.'],
    FIST: ['قبضة مقفولة', 'LOCK', '#ffedef', 'اقفل صوابعك على كفّك وحط الإبهام فوقهم.'],
    PALM: ['كف مفتوح', 'HOME', '#fff2df', 'افرد كفّك في اتجاه الكاميرا وثبّته، من غير ما تحرّكه لفوق أو لتحت.'],
    CALL: ['علامة الاتصال', 'BACK', '#f3ebff', 'افرد الإبهام والخنصر بس، زي علامة السماعة.'],
    POINT: ['السبابة مفرودة', 'MOVE', '#e8f1ff', 'افرد السبابة لوحدها لحدّ ما المؤشّر يظهر. حرّكها بهدوء علشان توجّهه لأي مكان في الشاشة.'],
    PINCH: ['ضم الإبهام والسبابة', 'TAP', '#f2ecff', 'وجّه المؤشّر بالسبابة الأول. لما يوصل للمكان اللي عايزه، المس طرف السبابة بالإبهام لحظة، وافتحهم تاني قبل الضغطة اللي بعدها.'],
    SWIPE: ['سحب بالكف المفتوح', 'SCROLL', '#e3f7f7', 'افرد إيدك وحرّكها فورًا لفوق أو لتحت، زي السحب على الشاشة. اقفل كفّك أو نزّل إيدك قبل ما تكرّر.'],
    BOTH: ['الكفّين مفتوحين', 'STOP', '#ffeedf', 'افرد الكفّين مع بعض لمدة ثانية ونص تقريبًا لإنهاء الجلسة. لو في إيدين بيعملوا حركتين مختلفتين مش هيتنفّذ أي أمر.']
  };
  const ids = Object.keys(poses);
  const adjustable = ['UP', 'DOWN', 'V', 'FIST', 'PALM', 'CALL'];
  const commands = ['LOUDER', 'QUIETER', 'APP', 'LOCK', 'HOME', 'BACK', 'RECENTS', 'OFF'];
  const defaults = () => ({ bindings: {UP:'LOUDER', DOWN:'QUIETER', V:'APP', FIST:'LOCK', PALM:'HOME', CALL:'BACK'},
    apps:{}, dwell:750, pointer:true, scroll:true });
  let config = defaults();
  let session = {mode:'idle', ready:false, camera:false, notifications:false, access:false};
  let page = 'home', highlighted = '', returnFocus, camera, generation = 0, toastTimer, demoTimer;
  let feedbackUntil = 0, example = 'UP';
  const storageKey = 'ishara:web:1';
  const web = phone ? null : createBrowserControls(toast, installHelp);
  if (web) {
    Object.assign(actions, web.actions);
    try {
      const saved = JSON.parse(localStorage.getItem(storageKey));
      if (saved) {
        for (const id of adjustable) {
          if (saved.bindings && commands.includes(saved.bindings[id])) config.bindings[id] = saved.bindings[id];
        }
        config.pointer = saved.pointer !== false;
        config.scroll = saved.scroll !== false;
        if ([500,750,1100].includes(saved.dwell)) config.dwell = saved.dwell;
      }
    } catch (_) { /* Storage is optional in an embedded browser. */ }
  }

  function post(kind, key = '', value = '') {
    if (phone) phone.post(kind, String(key), String(value));
  }
  function changed() {
    try { localStorage.setItem(storageKey, JSON.stringify(config)); } catch (_) { /* session only */ }
    renderSettings();
    if (camera) camera.configure(config);
  }
  function toast(text) {
    clearTimeout(toastTimer);
    $('toast').textContent = text;
    $('toast').hidden = false;
    toastTimer = setTimeout(() => { $('toast').hidden = true; }, 2900);
  }
  function command(id) { return config.bindings[id] || poses[id][1]; }
  function title(id) {
    const action = command(id);
    return action === 'APP' && config.apps[id] ? `فتح ${config.apps[id]}` : actions[action][0];
  }
  function duration(id) {
    const action = command(id);
    if (action === 'LOCK') return 2000;
    if (action === 'STOP') return 1600;
    if (id === 'PALM' && config.scroll) return Math.max(850,config.dwell);
    if (['LOUDER','QUIETER'].includes(action)) return Math.floor(config.dwell * 2/3);
    return config.dwell;
  }
  function guide(id) {
    const action = command(id);
    let text = poses[id][3];
    if (web) return text + web.hint(action);
    if (action === 'LOCK') text += ' ثبّت الحركة ثانيتين كاملتين. القفل بينهي الجلسة، وفتح القفل بيكون بطريقتك المعتادة.';
    if (['LOUDER','QUIETER'].includes(action)) text += ' طول ما إنت مثبّت الحركة، صوت الميديا هيتغيّر تدريجيًا.';
    if (action === 'APP') text += ' اختار «فتح تطبيق» من تحت علشان تحدد التطبيق.';
    return text;
  }
  function renderList(container, keys, quick) {
    const parent = $(container);
    parent.textContent = '';
    for (const id of keys) {
      const button = document.createElement('button');
      const action = command(id);
      button.className = `gesture ${quick ? '' : 'panel'}${highlighted === id ? ' current' : ''}`;
      button.dataset.pose = id;
      button.innerHTML = `<span class="tile" style="--tint:${poses[id][2]}"><img src="art/${id}.webp" alt=""></span>
        <span class="names"><strong></strong><small>${poses[id][0]}</small></span>
        <span class="action-icon">${icon(actions[action][1],23)}${icon('left',17)}</span>`;
      button.querySelector('strong').textContent = title(id);
      button.onclick = () => session.mode === 'demo' && quick ? runExample(id) : details(id);
      parent.append(button);
    }
  }
  function renderSettings() {
    renderList('quickList', adjustable.slice(0,5), true);
    renderList('customList', adjustable, false);
    renderList('fixedList', ids.filter(id => !adjustable.includes(id)), false);
    all('[data-time]').forEach(b => b.setAttribute('aria-pressed',String(+b.dataset.time === config.dwell)));
    all('[data-option]').forEach(b => b.setAttribute('aria-checked',String(config[b.dataset.option])));
    $('cameraState').textContent = session.camera ? 'مسموح' : 'مطلوب وقت تشغيل الجلسة';
    $('noticeState').textContent = session.notifications ? 'مسموح' : 'مطلوب لإيقاف الجلسة من أي تطبيق';
    $('accessState').textContent = session.access ? 'مفعّل للتحكّم في التطبيقات' : 'غير مفعّل • اختياري';
    $('enableAccess').hidden = session.access;
  }
  function highlight(id) {
    if (highlighted === id) return;
    highlighted = id;
    all('#quickList .gesture').forEach(b => b.classList.toggle('current', b.dataset.pose === id));
  }
  function editing() {
    const editing = page !== 'home' || !$('backdrop').hidden;
    post('editing', editing);
    if (web) web.clearPointer();
    // Start a fresh dwell when coming back from a dialog, even without a settings change.
    if (camera && !editing) camera.configure(config);
  }
  function changePage(name) {
    closeDialog();
    expand(false);
    if (name !== 'home') {
      if (['training','demo','pending','web'].includes(session.mode)) stop();
      if (web) web.pause();
    }
    page = name;
    for (const id of ['home','gestures','settings']) $(id).hidden = id !== page;
    all('nav button').forEach(button => {
      if (button.dataset.page === page) button.setAttribute('aria-current','page');
      else button.removeAttribute('aria-current');
    });
    editing();
    window.scrollTo(0,0);
  }
  function setButton(el, glyph, label) {
    el.innerHTML = icon(glyph) + `<span>${label}</span>`;
  }
  function updateSession() {
    if (web) web.clearPointer();
    const mode = session.mode;
    const idle = mode === 'idle', demo = mode === 'demo', active = !idle && !demo;
    $('viewer').dataset.mode = mode;
    $('simulation').hidden = !demo;
    const canvas = $('landmarks');
    canvas.hidden = !active;
    canvas.getContext('2d').clearRect(0, 0, canvas.width, canvas.height);
    $('feedback').hidden = !active;
    $('hands').hidden = true;
    $('hands').textContent = '';
    $('status').className = idle ? '' : demo ? 'demo' : session.ready ? 'live' : 'loading';
    $('status').querySelector('strong').textContent = idle ? 'الكاميرا متوقفة' : demo ? 'تجربة بدون كاميرا' :
      !session.ready ? 'جاري التشغيل…' : mode === 'training' ? 'وضع التدريب' : 'التحكّم شغّال';
    $('trial').hidden = active;
    $('start').classList.toggle('danger',active);
    if (idle) {
      setButton($('start'),'video',phone ? 'بدء التحكّم' : 'تشغيل الكاميرا');
      setButton($('trial'),phone ? 'lab' : 'play',phone ? 'وضع التدريب' : 'تجربة بدون كاميرا');
      $('privacyText').textContent = 'المعالجة على جهازك فقط، من غير تسجيل أو رفع صور.';
    } else if (demo) {
      setButton($('start'),'close','إنهاء التجربة');
      setButton($('trial'),'reset','إعادة الحركة');
      $('privacyText').textContent = 'استخدم السهمين أو اختار حركة من الدليل للمحاكاة.';
    } else {
      setButton($('start'),'stop',phone ? 'إيقاف الجلسة' : 'إيقاف الكاميرا');
      $('privacyText').textContent = web ? 'التحكّم جوّه الصفحة بس. الكاميرا بتقف لما تسيبها.' :
        mode === 'control' ? 'الكاميرا شغّالة في الخلفية. تقدر توقفها من الإشعار.' : 'تدريب فقط • مش هيتنفّذ أي أمر على الموبايل.';
      $('reading').textContent = session.ready ? 'ورّيني إيدك قدّام الكاميرا' :
        web ? 'اسمح لـ Chrome باستخدام الكاميرا' : 'لحظة وبنجهّز التتبّع…';
      $('progress').style.transform = 'scaleX(0)';
    }
    feedbackUntil = 0;
    highlight('');
  }
  function expand(on) {
    document.body.classList.toggle('expanded', on);
    $('expand').innerHTML = icon(on ? 'shrink' : 'expand');
    const label = on ? 'تصغير المعاينة' : 'تكبير المعاينة';
    $('expand').title = label;
    $('expand').setAttribute('aria-label', label);
  }

  // Dialog content is constant, or selected via known action keys. Installed app names use textContent only.
  function dialog(heading, body, pose) {
    if ($('backdrop').hidden) returnFocus = document.activeElement;
    $('backdrop').hidden = false;
    document.body.classList.add('modal-open');
    $('details').innerHTML = `${pose ? `<img src="art/${pose}.webp" alt="">` : ''}<h2 id="dialogTitle">${heading}</h2>${body}`;
    $('dialog').scrollTop = 0;
    $('dialog').focus();
    editing();
  }
  function closeDialog() {
    if ($('backdrop').hidden) return;
    $('backdrop').hidden = true;
    document.body.classList.remove('modal-open');
    if (returnFocus && returnFocus.isConnected) returnFocus.focus({preventScroll:true});
    editing();
  }
  const note = text => `<div class="note">${icon('info',19)}<span>${text}</span></div>`;
  const primary = (label,id='accept') => `<button class="btn primary" id="${id}">${label}</button>`;
  const secondary = (label,id) => `<button class="btn secondary" id="${id}">${label}</button>`;
  function installHelp() {
    dialog('إضافة للشاشة الرئيسية',`<ol class="steps">
      <li><strong>افتح إشارة في Chrome</strong><small>لو اللينك مفتوح جوّه تطبيق تاني، انسخه وافتحه في Chrome نفسه.</small></li>
      <li><strong>افتح قائمة التلات نقط ⋮</strong><small>اختار «إضافة إلى الشاشة الرئيسية» أو «تثبيت التطبيق»، وبعدين أكّد الإضافة.</small></li>
      </ol>${note('تقدر تستخدم إشارة هنا على طول، من غير تنزيل ملف APK. الإضافة اختيارية ومش بتدي صلاحيات للتحكّم في الموبايل.')}
      ${primary('تمام')}${secondary('نسخ الرابط','copyLink')}`);
    $('accept').onclick = closeDialog;
    $('copyLink').onclick = async () => {
      const address = new URL('./', location.href).href;
      try {
        await navigator.clipboard.writeText(address);
        closeDialog(); toast('تم نسخ الرابط');
      } catch (_) {
        // Clipboard access may be disabled in an embedded tab.
        $('copyLink').textContent = address;
        $('copyLink').style.cssText = 'white-space:normal;overflow-wrap:anywhere;user-select:all;direction:ltr';
      }
    };
  }
  function help() {
    if (web) {
      dialog('إشارة على Chrome',`<ol class="steps">
        <li><strong>جرّب المشغّل</strong><small>دوس زر التشغيل واسمع المقطع التجريبي، أو اختار من علامة المجلّد ملف صوت أو فيديو من جهازك. الملف مش بيترفع.</small></li>
        <li><strong>شغّل الكاميرا</strong><small>اختار «تشغيل الكاميرا» ثم «سماح». أول مرة هتحتاج إنترنت لتحميل ملفات التعرّف. ثبّت الموبايل وخلّي إيدك كلها ظاهرة في إضاءة كويسة.</small></li>
        <li><strong>ثبّت الحركة</strong><small>ارفع الإبهام علشان تعلّي الصوت، ونزّله علشان توطّيه. علامة النصر بتشغّل المقطع أو توقفه مؤقتًا. تقدر تغيّر الوظائف من «الحركات».</small></li>
        <li><strong>اضغط ومرّر</strong><small>وجّه المؤشّر بالسبابة لزرّ في المشغّل وضمّ الإبهام ليها علشان تضغط. اسحب بكفّك المفتوح لفوق أو لتحت لتمرير الصفحة.</small></li>
        <li><strong>أوقف الكاميرا</strong><small>ثبّت الكفّين مفتوحين، اضغط «إيقاف الكاميرا» أو سيب الصفحة. أي إيد قدّام الكاميرا ممكن تنفّذ أمر.</small></li>
        </ol>${note('الأوامر جوّه الصفحة دي بس. Chrome مش بيغيّر صوت الجهاز، ولا بيقفل الموبايل أو بيتحكّم في تطبيقات تانية.')}${primary('تمام')}`);
      $('accept').onclick = closeDialog;
      return;
    }
    dialog('إزاي تستخدم إشارة؟',`<ol class="steps">
      <li><strong>ثبّت الموبايل قدّامك</strong><small>خلّي كفّك كله ظاهر للكاميرا الأمامية، في إضاءة كويسة. ينفع تستخدم اليمين أو الشمال.</small></li>
      <li><strong>جرّب قبل التحكّم</strong><small>اختار وضع التدريب. ثبّت الحركة لحد ما الشريط يكتمل ونزّل إيدك بعد كل أمر.</small></li>
      <li><strong>اتحكّم على أندرويد</strong><small>من التطبيق اسمح بالكاميرا والإشعارات. للصوت اضغط «بدء التحكّم». للنقر والرجوع والقفل وفتح التطبيقات، فعّل «إشارة» في تسهيل الاستخدام. اختار التطبيق من صفحة الحركات.</small></li>
      <li><strong>استخدم المؤشّر</strong><small>وجّه السبابة، وبعدين ضمّها للإبهام للضغط. للسحب حرّك كفّك المفتوح لفوق أو لتحت.</small></li>
      <li><strong>أوقف الجلسة</strong><small>افتح الكفّين قدّام الكاميرا، أو اضغط إيقاف في التطبيق أو الإشعار. قفل الشاشة بينهي الجلسة.</small></li>
      </ol>${note('أي إيد في مجال الكاميرا ممكن تنفّذ أمر أثناء التحكّم. التطبيق مش بيقرأ الشاشة ومش بيفتح قفل الجهاز.')}${primary('تمام')}`);
    $('accept').onclick = closeDialog;
  }
  function assign(id, action) {
    closeDialog();
    if (phone) post('assign', id, action);
    else {
      config.bindings[id] = action;
      delete config.apps[id];
      changed();
    }
    if (web || action !== 'APP') toast('تم حفظ الحركة');
  }
  function details(id) {
    const edit = adjustable.includes(id);
    let markup = `<p>${guide(id)}</p>`;
    if (edit) {
      markup += `<h3>وظيفة الحركة</h3><div class="choices">${commands.map(k =>
        `<button data-command="${k}" aria-pressed="${command(id) === k}">${icon(actions[k][1])}${actions[k][0]}</button>`).join('')}</div>`;
      if (command(id) === 'APP' && config.apps[id]) markup += '<p id="assigned"></p>';
    } else if (id !== 'BOTH') {
      const toggle = id === 'SWIPE' ? 'scroll' : 'pointer';
      markup += note(config[toggle] ? 'تقدر توقف الميزة دي من الإعدادات.' : 'الميزة دي متوقفة. فعّلها من الإعدادات.');
    }
    if (!phone) markup += primary('جرّب الحركة بدون كاميرا','sample');
    else if (!edit) markup += primary('تمام');
    dialog(poses[id][0],markup,id);
    if ($('assigned')) $('assigned').textContent = `التطبيق الحالي: ${config.apps[id]}`;
    all('[data-command]').forEach(b => { b.onclick = () => assign(id,b.dataset.command); });
    if ($('sample')) $('sample').onclick = () => runExample(id);
    if ($('accept')) $('accept').onclick = closeDialog;
  }
  function pointerHelp() {
    dialog('مؤشّر الإيد',`<ol class="steps">
      <li><strong>وجّه</strong><small>${poses.POINT[3]}</small></li>
      <li><strong>اضغط</strong><small>${poses.PINCH[3]}</small></li>
      <li><strong>مرّر</strong><small>${poses.SWIPE[3]}</small></li>
      </ol>${note(phone ? 'التنفيذ جوّه التطبيقات بيحتاج إذن تسهيل الاستخدام على أندرويد. بعض الشاشات المحمية مش بتقبل النقر.' : 'المؤشّر بيضغط على أدوات المشغّل وزرّ التكبير وإيقاف الكاميرا بس. اختيار ملف أو إضافة للشاشة الرئيسية محتاج لمسة منك.')}
      ${primary(phone || session.mode === 'web' ? 'تمام' : 'تشغيل الكاميرا')}`,'POINT');
    $('accept').onclick = () => {
      closeDialog();
      if (web && session.mode !== 'web' && session.mode !== 'pending') start('web');
    };
  }

  function runExample(id) {
    if (page !== 'home') changePage('home');
    closeDialog();
    if (session.mode !== 'demo') {
      if (web) web.pause();
      stop();
      session.mode = 'demo';
      updateSession();
    }
    clearTimeout(demoTimer);
    example = id;
    if (!document.body.classList.contains('expanded')) $('viewer').scrollIntoView({block:'nearest'});
    highlight(id);
    const el = $('exampleHand').parentElement;
    el.classList.remove('playing');
    $('exampleHand').src = `art/${id}.webp`;
    $('exampleName').textContent = poses[id][0];
    $('exampleAction').textContent = 'ثبّت الحركة…';
    const meter = $('exampleProgress');
    meter.style.transition = 'none';
    meter.style.transform = 'scaleX(0)';
    void meter.offsetWidth;
    el.classList.add('playing');
    const ms = duration(id);
    meter.style.transition = `transform ${ms}ms linear`;
    meter.style.transform = 'scaleX(1)';
    demoTimer = setTimeout(() => {
      $('exampleAction').textContent = title(id);
    }, ms);
  }
  function stop() {
    generation++;
    clearTimeout(demoTimer);
    if (phone) { post('stop'); return; }
    if (camera) camera.close();
    camera = null;
    session.mode = 'idle'; session.ready = false;
    updateSession();
  }
  async function start(mode) {
    if (session.mode === 'demo') stop();
    if (phone) {
      if (session.camera && session.notifications) return post('start',mode);
      dialog('تشغيل الكاميرا',`<p>الكاميرا الأمامية بتتعرّف على حركة إيدك من غير ما تحفظ الصور. الإشعار بيسمح لك توقف الجلسة في أي وقت.</p>
        ${note(mode === 'training' ? 'التدريب مش بينفّذ أي أوامر وبيتوقف لما تسيب التطبيق.' : 'الكاميرا هتفضل شغّالة بعد ما تخرج من التطبيق. أي إيد قدّامها ممكن تنفّذ أمر لحد ما توقف الجلسة أو تقفل الشاشة.')}
        ${primary('متابعة')}`);
      $('accept').onclick = () => { closeDialog(); post('start', mode); };
      return;
    }
    const ticket = ++generation;
    session.mode = 'pending'; updateSession();
    if (!document.body.classList.contains('expanded')) $('viewer').scrollIntoView({block:'nearest'});
    try {
      if (!window.isSecureContext || !navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
        throw new DOMException('Camera requires a secure context','SecurityError');
      }
      const trainer = await import('./trainer.mjs');
      if (ticket !== generation) return;
      if (document.hidden) return stop();
      camera = trainer.create(config, frame => {
        if (ticket !== generation || document.hidden || session.mode !== 'web') return;
        if (frame.action === 'STOP') { stop(); toast('الكاميرا اتوقفت'); return; }
        if (page !== 'home' || !$('backdrop').hidden) return;
        const feedback = web.apply(frame);
        if (ticket === generation) renderFrame(frame, feedback);
      }, () => {
        if (ticket === generation) { stop(); toast('الكاميرا اتوقفت. جرّب تشغيلها تاني.'); }
      });
      await camera.open(() => {
        if (ticket === generation) $('reading').textContent = 'بنجهّز التعرّف على الإيد… أول مرة ممكن تاخد شوية';
      });
      if (ticket !== generation) return;
      session.mode = 'web'; session.ready = true;
      updateSession();
    } catch (error) {
      if (ticket !== generation) return;
      stop();
      const reasons = {
        SecurityError: 'افتح رابط HTTPS في Chrome نفسه، مش جوّه متصفح تطبيق تاني.',
        NotAllowedError: 'اسمح باستخدام الكاميرا من أيقونة إعدادات الموقع جنب العنوان في Chrome، واتأكد إن Chrome نفسه عنده إذن الكاميرا من إعدادات الموبايل.',
        NotFoundError: 'مفيش كاميرا متاحة. جرّب من موبايل فيه كاميرا أمامية.',
        NotReadableError: 'اقفل أي برنامج تاني بيستخدم الكاميرا وحاول تاني.'
      };
      const reason = reasons[error.name] || 'اتأكد إن الإنترنت شغّال أول مرة لتحميل ملفات التعرّف، وافتح الصفحة في إصدار حديث من Chrome.';
      const external = window.top !== window ? primary('افتح في تبويب مستقل','external') : '';
      dialog('تعذّر تشغيل الكاميرا', `<p>${reason}</p>${external}${primary('حاول تاني','retry')}${secondary('جرّب بدون كاميرا','accept')}`);
      if ($('external')) $('external').onclick = () => window.open('./','_blank','noopener');
      $('accept').onclick = () => runExample('UP');
      $('retry').onclick = () => { closeDialog(); start('web'); };
    }
  }

  const bones = [[0,1,2,3,4],[0,5,6,7,8],[5,9,10,11,12],[9,13,14,15,16],[13,17,18,19,20],[17,0]];
  function draw(frame) {
    const canvas = $('landmarks');
    const ratio = Math.min(window.devicePixelRatio || 1,2);
    const w = canvas.clientWidth, h = canvas.clientHeight;
    if (!w || !h) return;
    if (canvas.width !== Math.round(w*ratio) || canvas.height !== Math.round(h*ratio)) {
      canvas.width = Math.round(w*ratio); canvas.height = Math.round(h*ratio);
    }
    const ctx = canvas.getContext('2d');
    ctx.setTransform(ratio,0,0,ratio,0,0);
    ctx.clearRect(0,0,w,h);
    const scale = Math.min(w/frame.width,h/frame.height);
    ctx.lineWidth=2; ctx.lineCap='round';ctx.lineJoin='round';
    for (const hand of frame.hands) {
      const points = hand.points.map(([x,y]) => [w/2+(x-.5)*frame.width*scale,h/2+(y-.5)*frame.height*scale]);
      ctx.strokeStyle = hand.right ? '#b29eff' : '#65f5d0';
      ctx.shadowColor=ctx.strokeStyle; ctx.shadowBlur=8;
      ctx.beginPath();
      for (const line of bones) {
        ctx.moveTo(...points[line[0]]);
        for (let i=1; i<line.length; i++) ctx.lineTo(...points[line[i]]);
      }
      ctx.stroke();ctx.fillStyle='#f7f9ff';
      points.forEach(([x,y],i) => {
        ctx.beginPath(); ctx.arc(x,y,i%4===0 ? 4.1 : 2.8,0,Math.PI*2);ctx.fill();
      });
    }
    ctx.shadowBlur=0;
    if (phone && frame.cursor && (session.mode === 'training' || !session.access)) {
      const [x,y] = frame.cursor;
      ctx.strokeStyle='#fff';ctx.fillStyle='#7654ec';ctx.lineWidth=3;
      ctx.beginPath();ctx.arc(12+x*(w-24),12+y*(h-24),frame.pose === 'PINCH' ? 7 : 11,0,Math.PI*2);ctx.fill();ctx.stroke();
    }
  }
  function renderFrame(frame, feedback) {
    if (page !== 'home' || !$('backdrop').hidden || session.mode === 'idle' || session.mode === 'demo') return;
    draw(frame);
    const meter = $('progress');
    $('hands').hidden = !frame.hands.length;
    const handHtml = frame.hands.map(hand => `<div class="hand-count"><span>${hand.right?'يمين':'شمال'}</span>${[0,1,2,3,4].map(i =>
      `<i class="${(1<<i) & hand.fingers ? 'up' : ''}"></i>`).join('')}</div>`).join('');
    if (handHtml !== $('hands').innerHTML) $('hands').innerHTML = handHtml;
    const now = performance.now();
    if (now < feedbackUntil && !frame.action) return;
    const id = frame.pose.startsWith('SWIPE') ? 'SWIPE' : frame.pose;
    highlight(id);
    let status = frame.hands.length > 1 ? 'استخدم إيد واحدة للأوامر' : frame.hands.length ? 'ثبّت حركة من الدليل' : 'ورّيني إيدك قدّام الكاميرا';
    if (poses[id]) status = poses[id][0];
    if (id === 'POINT' && session.mode === 'control' && !session.access) status = 'فعّل تسهيل الاستخدام للتحكّم بالمؤشّر';
    if (id === 'POINT' && !config.pointer) status = 'المؤشّر متوقّف في الإعدادات';
    if (frame.action) {
      feedbackUntil = now + 900;
      status = feedback || frame.error || (frame.action.startsWith('SCROLL') ? actions[frame.action][0] : title(id));
    }
    if ($('reading').textContent !== status) $('reading').textContent = status;
    meter.style.transform = `scaleX(${frame.progress || 0})`;
  }

  function back() {
    if (!$('backdrop').hidden) closeDialog();
    else if (document.body.classList.contains('expanded')) expand(false);
    else if (page !== 'home') changePage('home');
    else if (session.mode === 'demo') stop();
    else return false;
    return true;
  }
  document.addEventListener('keydown', e => {
    if (e.key === 'Escape') back();
    if (!$('backdrop').hidden && e.key === 'Tab') {
      const buttons = all('#dialog button');
      const first = buttons[0], last = buttons[buttons.length-1];
      if (e.shiftKey && [first,$('dialog')].includes(document.activeElement)) { e.preventDefault();last.focus(); }
      else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
    }
  });
  all('[data-page]').forEach(b => { b.onclick = () => changePage(b.dataset.page); });
  all('[data-help]').forEach(b => { b.onclick = help; });
  all('[data-access]').forEach(b => { b.onclick = () => post('access'); });
  all('[data-permissions]').forEach(b => { b.onclick = () => post('permissions'); });
  all('[data-option]').forEach(b => { b.onclick = () => {
    const k = b.dataset.option;
    if (phone) post('option',k,!config[k]);
    else { config[k] = !config[k]; changed(); }
  }; });
  all('[data-time]').forEach(b => { b.onclick = () => {
    if (phone) post('option','dwell',b.dataset.time);
    else { config.dwell = +b.dataset.time; changed(); }
  }; });
  all('[data-step]').forEach(b => { b.onclick = () => runExample(ids[(ids.indexOf(example)+ids.length+Number(b.dataset.step))%ids.length]); });
  $('reset').onclick = () => {
    dialog('استعادة الإعدادات؟',`<p>هترجع وظائف الحركات وسرعة الاستجابة والمؤشّر للوضع الافتراضي${phone ? '، وهيتم مسح اختيارات التطبيقات' : ''}.</p>${primary('استعادة الافتراضي')}${secondary('إلغاء','cancel')}`);
    $('cancel').onclick = closeDialog;
    $('accept').onclick = () => {
      closeDialog();
      if (phone) post('reset'); else { config = defaults(); changed(); }
      toast('رجّعنا الإعدادات الافتراضية');
    };
  };
  $('dismiss').onclick = closeDialog;
  $('backdrop').onclick = e => { if(e.target === $('backdrop')) closeDialog(); };
  $('pointerGuide').onclick = pointerHelp;
  $('expand').onclick = () => expand(!document.body.classList.contains('expanded'));
  $('start').onclick = () => session.mode === 'idle' ? start(phone ? 'control' : 'web') : stop();
  $('trial').onclick = () => phone ? start('training') : runExample(session.mode === 'demo' ? example : 'UP');
  if (web) {
    const leave = () => {
      web.pause();
      if (camera || session.mode === 'pending') stop();
    };
    document.addEventListener('visibilitychange', () => { if (document.hidden) leave(); });
    window.addEventListener('pagehide',leave);
  }
  if (phone) window.Ishara = {
    update(data) {
      const {bindings, apps, dwell, pointer, scroll} = data;
      config = {bindings, apps, dwell, pointer, scroll};
      session = data;
      renderSettings();
      updateSession();
    },
    frame:renderFrame, back
  };
  renderSettings();
  updateSession();
  post('ready');
})();
