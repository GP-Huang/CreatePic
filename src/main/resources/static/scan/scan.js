/*!
 * 通用扫码组件（图片识别 + 实时摄像头扫）
 *
 * —— 任何页面只要加一行就能用 ——
 *   <script src="/scan/scan.js"></script>
 *
 *   // 1) 拍照/选图识别
 *   Scan.pickImage({ onCode: t => alert(t), onError: e => alert(e) });
 *
 *   // 2) 实时摄像头扫（自建全屏遮罩，扫到自动关闭）
 *   Scan.open({ onCode: t => alert(t), title: '扫快递条码' });
 *
 *   // 3) 只想要"图片 → 文本"，自己画 UI
 *   Scan.decodeFile(file).then(text => { ... 没识别到是 null ... });
 *
 *   // 4) 环境探测（决定要不要显示按钮）
 *   Scan.capabilities() → { secure, camera, detector, zbar, zxing }
 *
 * 依赖按需懒加载，页面不需要自己引入：
 *   - 原生 BarcodeDetector（系统自带；只有支持一维码时才用）
 *   - zbar-wasm.js / zxing.js（默认从 /kuaidi/ 加载，可用 Scan.libBase 改）
 *
 * 说明：图片**不会上传**，全部在浏览器里解码；只在识别成功后把文本交给调用方。
 */
(function (global) {
  'use strict';

  var LIB_BASE = '/kuaidi/';
  // 快递面单常见码制：限定范围比全码制搜索快一个量级
  var WANTED = ['code_128', 'code_39', 'code_93', 'codabar', 'ean_13', 'ean_8', 'itf', 'upc_a', 'upc_e', 'qr_code'];
  var ONE_D = ['code_128', 'code_39', 'code_93', 'codabar', 'ean_13', 'ean_8', 'itf', 'upc_a', 'upc_e'];

  // ==================== 依赖懒加载 ====================

  var loading = {};

  function loadScript(src) {
    if (loading[src]) return loading[src];
    loading[src] = new Promise(function (resolve, reject) {
      var s = document.createElement('script');
      s.src = src;
      s.async = true;
      s.onload = function () { resolve(true); };
      s.onerror = function () { delete loading[src]; reject(new Error('加载失败：' + src)); };
      document.head.appendChild(s);
    });
    return loading[src];
  }

  function ensureZbar() {
    if (global.zbarWasm) return Promise.resolve(true);
    return loadScript(LIB_BASE + 'zbar-wasm.js').then(function () { return !!global.zbarWasm; }, function () { return false; });
  }

  function ensureZXing() {
    if (global.ZXing && global.ZXing.BrowserMultiFormatReader) return Promise.resolve(true);
    return loadScript(LIB_BASE + 'zxing.js').then(function () {
      return !!(global.ZXing && global.ZXing.BrowserMultiFormatReader);
    }, function () { return false; });
  }

  // ==================== 能力探测 ====================

  function capabilities() {
    var hasDetector = ('BarcodeDetector' in global);
    return {
      secure: !!global.isSecureContext,
      camera: !!(navigator.mediaDevices && navigator.mediaDevices.getUserMedia),
      detector: hasDetector,
      zbar: !!global.zbarWasm,
      zxing: !!(global.ZXing && global.ZXing.BrowserMultiFormatReader)
    };
  }

  var detectorPromise = null;

  /** 懒创建 BarcodeDetector；若系统不支持任何一维码，直接返回 null（让 zbar 上） */
  function createDetector() {
    if (detectorPromise) return detectorPromise;
    detectorPromise = new Promise(function (resolve) {
      if (!('BarcodeDetector' in global)) { resolve(null); return; }
      var Ctor = global.BarcodeDetector;
      var formatsP = (Ctor.getSupportedFormats ? Ctor.getSupportedFormats() : Promise.resolve(null));
      Promise.resolve(formatsP).then(function (sup) {
        var formats = null;
        if (sup && sup.length) {
          var hit = WANTED.filter(function (f) { return sup.indexOf(f) >= 0; });
          var hasOneD = hit.some(function (f) { return ONE_D.indexOf(f) >= 0; });
          if (!hasOneD) { resolve(null); return; }
          formats = hit;
        }
        try {
          resolve(formats ? new Ctor({ formats: formats }) : new Ctor());
        } catch (e) {
          try { resolve(new Ctor()); } catch (e2) { resolve(null); }
        }
      }).catch(function () {
        try { resolve(new Ctor()); } catch (e) { resolve(null); }
      });
    });
    return detectorPromise;
  }

  // ==================== 图片解码 ====================

  function loadImage(file) {
    return new Promise(function (resolve, reject) {
      var url = URL.createObjectURL(file);
      var img = new Image();
      img.onload = function () { URL.revokeObjectURL(url); resolve(img); };
      img.onerror = function () { URL.revokeObjectURL(url); reject(new Error('图片加载失败')); };
      img.src = url;
    });
  }

  /** 旋转 + 等比缩放到 maxW，用于识别竖排/倒置条码 */
  function drawRotated(img, rot, maxW) {
    var w = img.naturalWidth, h = img.naturalHeight;
    var canvas = document.createElement('canvas');
    var baseW = (rot === 90 || rot === 270) ? h : w;
    var baseH = (rot === 90 || rot === 270) ? w : h;
    var scale = Math.min(1, maxW / baseW);
    canvas.width = Math.max(1, Math.round(baseW * scale));
    canvas.height = Math.max(1, Math.round(baseH * scale));
    var ctx = canvas.getContext('2d', { willReadFrequently: true });
    ctx.fillStyle = '#fff';
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    ctx.translate(canvas.width / 2, canvas.height / 2);
    ctx.rotate(rot * Math.PI / 180);
    ctx.drawImage(img, -w * scale / 2, -h * scale / 2, w * scale, h * scale);
    return canvas;
  }

  /** 用 zbar 扫一个 canvas */
  function zbarCanvas(canvas) {
    if (!global.zbarWasm) return Promise.resolve(null);
    try {
      var ctx = canvas.getContext('2d', { willReadFrequently: true });
      var symbols = global.zbarWasm.scanImageData(ctx.getImageData(0, 0, canvas.width, canvas.height));
      if (symbols && typeof symbols.then === 'function') {
        return symbols.then(function (s) { return (s && s.length) ? s[0].decode() : null; });
      }
      return Promise.resolve((symbols && symbols.length) ? symbols[0].decode() : null);
    } catch (e) {
      return Promise.resolve(null);
    }
  }

  function zxHints() {
    var ZXing = global.ZXing;
    var h = new Map();
    h.set(ZXing.DecodeHintType.TRY_HARDER, true);
    h.set(ZXing.DecodeHintType.POSSIBLE_FORMATS, [
      ZXing.BarcodeFormat.CODE_128, ZXing.BarcodeFormat.CODE_39, ZXing.BarcodeFormat.CODE_93,
      ZXing.BarcodeFormat.EAN_13, ZXing.BarcodeFormat.EAN_8, ZXing.BarcodeFormat.ITF,
      ZXing.BarcodeFormat.CODABAR, ZXing.BarcodeFormat.UPC_A, ZXing.BarcodeFormat.UPC_E,
      ZXing.BarcodeFormat.QR_CODE, ZXing.BarcodeFormat.DATA_MATRIX
    ]);
    return h;
  }

  function decodeWithZXing(img) {
    return ensureZXing().then(function (ok) {
      if (!ok) return null;
      var reader = new global.ZXing.BrowserMultiFormatReader(zxHints());
      return reader.decodeFromImageElement(img)
        .then(function (r) { return r ? r.getText() : null; })
        .catch(function () { return null; })
        .then(function (v) { try { reader.reset(); } catch (e) {} return v; });
    });
  }

  function decodeWithZbar(file) {
    return ensureZbar().then(function (ok) {
      if (!ok) return null;
      return loadImage(file).then(function (img) {
        var tries = [[0, 1600], [90, 1000], [270, 1000], [180, 1000]];
        var i = 0;
        function next() {
          if (i >= tries.length) return null;
          var t = tries[i++];
          return zbarCanvas(drawRotated(img, t[0], t[1])).then(function (code) {
            return code ? code : next();
          });
        }
        return next();
      });
    }).catch(function () { return null; });
  }

  /** 图片文件 → 条码文本（识别不到返回 null），全程本地解码、不上传 */
  function decodeFile(file) {
    if (!file) return Promise.resolve(null);
    return createDetector().then(function (det) {
      if (!det || !global.createImageBitmap) return null;
      return global.createImageBitmap(file)
        .then(function (bmp) { return det.detect(bmp); })
        .then(function (codes) { return (codes && codes.length) ? codes[0].rawValue : null; })
        .catch(function () { return null; });
    }).then(function (hit) {
      if (hit) return hit;
      return decodeWithZbar(file);
    }).then(function (hit) {
      if (hit) return hit;
      return loadImage(file).then(decodeWithZXing).catch(function () { return null; });
    });
  }

  /**
   * 把图片/视频帧压成 JPEG。
   * @param {Blob|File} src     源图片（视频帧用 frameBlob）
   * @param {number} maxSide    长边上限，默认 1920
   * @param {number} quality    JPEG 质量，默认 0.8
   * @returns {Promise<Blob|null>}
   */
  function compress(src, maxSide, quality) {
    maxSide = maxSide || 1920;
    quality = quality || 0.8;
    return loadImage(src).then(function (img) {
      return new Promise(function (resolve) {
        var iw = img.naturalWidth, ih = img.naturalHeight;
        var scale = Math.min(1, maxSide / Math.max(iw, ih));
        var c = document.createElement('canvas');
        c.width = Math.max(1, Math.round(iw * scale));
        c.height = Math.max(1, Math.round(ih * scale));
        var ctx = c.getContext('2d');
        ctx.fillStyle = '#fff';
        ctx.fillRect(0, 0, c.width, c.height);
        ctx.drawImage(img, 0, 0, c.width, c.height);
        if (!c.toBlob) { resolve(null); return; }
        c.toBlob(function (b) { resolve(b); }, 'image/jpeg', quality);
      });
    }).catch(function () { return null; });
  }

  /** 从 <video> 当前帧截一张 JPEG */
  function frameBlob(video, maxSide, quality) {
    return new Promise(function (resolve) {
      var vw = video.videoWidth, vh = video.videoHeight;
      if (!vw || !vh) { resolve(null); return; }
      var scale = Math.min(1, (maxSide || 1920) / Math.max(vw, vh));
      var c = document.createElement('canvas');
      c.width = Math.max(1, Math.round(vw * scale));
      c.height = Math.max(1, Math.round(vh * scale));
      var ctx = c.getContext('2d');
      ctx.drawImage(video, 0, 0, c.width, c.height);
      if (!c.toBlob) { resolve(null); return; }
      c.toBlob(function (b) { resolve(b); }, 'image/jpeg', quality || 0.8);
    });
  }

  /** 弹系统「拍照 / 选图」，识别后回调 */
  function pickImage(opts) {
    opts = opts || {};
    var input = document.createElement('input');
    input.type = 'file';
    input.accept = 'image/*';
    if (opts.capture) input.setAttribute('capture', opts.capture === true ? 'environment' : opts.capture);
    input.style.display = 'none';
    document.body.appendChild(input);
    input.addEventListener('change', function () {
      var f = input.files && input.files[0];
      setTimeout(function () { if (input.parentNode) input.parentNode.removeChild(input); }, 0);
      if (!f) return;
      if (opts.onStatus) opts.onStatus('正在识别条码…');
      decodeFile(f).then(function (code) {
        if (opts.onStatus) opts.onStatus('');
        // 第二个参数把原文件一并交回（需要上传留证图时直接用）
        if (code) { if (opts.onCode) opts.onCode(code, f); }
        else if (opts.onError) opts.onError('没识别到条码，请拍清楚重试');
      }).catch(function (e) {
        if (opts.onError) opts.onError((e && e.message) || '识别失败');
      });
    });
    input.click();
  }

  // ==================== 实时扫（自建遮罩 UI） ====================

  var ui = null;
  var state = { active: false, stream: null, vfcId: 0, timer: null, reader: null, torchTrack: null, torchOn: false };

  /** 关闭后保持摄像头的时间（毫秒，0 = 立即关）：10 秒内再次点「实时扫」秒开 */
  var warmMs = 10000;
  var warmTimer = null;

  function isStreamLive(s) {
    try {
      var tracks = s && s.getVideoTracks ? s.getVideoTracks() : [];
      return tracks.length > 0 && tracks[0].readyState === 'live';
    } catch (e) { return false; }
  }

  function clearWarm() {
    if (warmTimer) { clearTimeout(warmTimer); warmTimer = null; }
  }

  /** 真停：停轨 + 解绑 video（立即释放摄像头） */
  function stopStream() {
    clearWarm();
    if (state.stream) {
      try { state.stream.getTracks().forEach(function (t) { t.stop(); }); } catch (e) {}
      state.stream = null;
    }
    if (ui && ui.video) {
      try { ui.video.pause(); } catch (e) {}
      try { ui.video.srcObject = null; } catch (e) {}
    }
    state.torchTrack = null;
    state.torchOn = false;
  }

  /** 保温：流不停，warmMs 后自动释放 */
  function scheduleWarmStop() {
    clearWarm();
    if (!warmMs || warmMs <= 0) { stopStream(); return; }
    warmTimer = setTimeout(function () { warmTimer = null; stopStream(); }, warmMs);
  }

  function injectStyle() {
    if (document.getElementById('scan-style')) return;
    var css = '' +
      '.scan-mask{position:fixed;inset:0;background:rgba(0,0,0,.86);z-index:3000;display:none;padding:12px;overflow:auto;-webkit-overflow-scrolling:touch;}' +
      '.scan-mask.show{display:block;}' +
      '.scan-panel{width:100%;max-width:520px;margin:4vh auto 0;color:#fff;font-family:"Microsoft YaHei","PingFang SC",-apple-system,sans-serif;}' +
      '.scan-head{display:flex;align-items:center;justify-content:space-between;margin-bottom:8px;font-size:15px;font-weight:700;}' +
      '.scan-actions{display:flex;align-items:center;gap:8px;}' +
      '.scan-x{border:0;background:rgba(255,255,255,.16);color:#fff;width:32px;height:32px;border-radius:50%;font-size:16px;line-height:1;cursor:pointer;}' +
      '.scan-torch{border:0;background:rgba(255,255,255,.16);color:#fff;width:32px;height:32px;border-radius:50%;font-size:15px;line-height:1;cursor:pointer;}' +
      '.scan-torch.on{background:rgba(255,255,255,.9);color:#20233a;}' +
      '.scan-video{width:100%;max-height:52vh;border-radius:14px;background:#000;display:block;object-fit:contain;}' +
      '.scan-video-wrap{position:relative;border-radius:14px;overflow:hidden;background:#000;}' +
      '.scan-guide{position:absolute;left:6%;right:6%;top:17.5%;height:65%;border:2px solid rgba(70,230,160,.95);border-radius:12px;pointer-events:none;box-shadow:0 0 0 1px rgba(0,0,0,.25) inset;}' +
      '.scan-guide:after{content:"";position:absolute;inset:0;border-radius:10px;box-shadow:0 0 0 9999px rgba(0,0,0,.28);}' +
      '.scan-shoot{display:block;width:100%;margin-top:10px;padding:14px;border:0;border-radius:12px;background:linear-gradient(135deg,#22a06b,#3fc08a);color:#fff;font-size:16px;font-weight:800;cursor:pointer;font-family:inherit;}' +
      '.scan-shoot:active{transform:scale(.98);}' +
      '.scan-status{margin-top:8px;font-size:12px;color:#cbd0e0;text-align:center;min-height:18px;line-height:1.6;}' +
      '.scan-tip{margin-top:2px;font-size:11px;color:#8f95a8;text-align:center;line-height:1.6;}';
    var st = document.createElement('style');
    st.id = 'scan-style';
    st.textContent = css;
    document.head.appendChild(st);
  }

  function buildUI() {
    if (ui) return ui;
    injectStyle();
    var mask = document.createElement('div');
    mask.className = 'scan-mask';
    mask.innerHTML =
      '<div class="scan-panel">' +
        '<div class="scan-head"><span class="scan-title">扫码</span>' +
          '<span class="scan-actions">' +
            '<button class="scan-torch" type="button" title="手电筒" style="display:none">🔅</button>' +
            '<button class="scan-x" type="button" aria-label="关闭">✕</button>' +
          '</span></div>' +
        '<div class="scan-video-wrap"><video class="scan-video" playsinline autoplay muted></video>' +
          '<div class="scan-guide"></div></div>' +
        '<div class="scan-status"></div>' +
        '<button class="scan-shoot" type="button" style="display:none">📸 拍照识别</button>' +
        '<div class="scan-tip">把条码横向放进<b>绿框</b>，占框宽一半以上；离 15~25cm</div>' +
      '</div>';
    document.body.appendChild(mask);
    ui = {
      mask: mask,
      title: mask.querySelector('.scan-title'),
      video: mask.querySelector('.scan-video'),
      status: mask.querySelector('.scan-status'),
      shoot: mask.querySelector('.scan-shoot'),
      torch: mask.querySelector('.scan-torch')
    };
    mask.querySelector('.scan-x').addEventListener('click', function () { close(); });
    return ui;
  }

  function setStatus(text) {
    if (ui && ui.status) ui.status.textContent = text || '';
  }

  /** 手电按钮状态同步 */
  function syncTorchBtn() {
    if (!ui || !ui.torch) return;
    ui.torch.classList.toggle('on', !!state.torchOn);
    ui.torch.textContent = state.torchOn ? '🔆' : '🔅';
  }

  /** 开关手电（不支持/被拒绝时不报错） */
  function toggleTorch() {
    var track = state.torchTrack;
    if (!track) return;
    var on = !state.torchOn;
    try {
      var p = track.applyConstraints({ advanced: [{ torch: on }] });
      if (p && p.then) {
        p.then(function () { state.torchOn = on; syncTorchBtn(); }, function () {});
      } else {
        state.torchOn = on;
        syncTorchBtn();
      }
    } catch (e) {}
  }

  /** 强收输入法：blur + 隐藏只读输入框兜底（安卓部分机型只 blur 不收起） */
  function dismissKeyboard() {
    try {
      var ae = document.activeElement;
      if (ae && ae !== document.body && ae.blur) ae.blur();
    } catch (e) {}
    try {
      var probe = document.createElement('input');
      probe.setAttribute('readonly', 'readonly');
      probe.style.cssText = 'position:fixed;left:-9999px;top:0;width:1px;height:1px;opacity:0;';
      document.body.appendChild(probe);
      probe.focus();
      probe.blur();
      document.body.removeChild(probe);
    } catch (e) {}
  }

  /** 实时扫：opts = { onCode, onError, onClose, title } */
  function open(opts) {
    opts = opts || {};
    var caps = capabilities();
    if (!caps.secure || !caps.camera) {
      var msg = !caps.secure
        ? '当前是 http 访问，浏览器禁止调用摄像头：请用 https，或用 Chrome 把该地址加入白名单'
        : '当前浏览器不支持摄像头调用';
      if (opts.onError) opts.onError(msg); else alert(msg);
      return Promise.resolve();
    }
    if (state.active) return Promise.resolve();

    // 有保温中的摄像头就直接复用（省掉 getUsermedia 的 0.3~1s 启动时间）
    clearWarm();
    // 手机上先把输入法收起来，否则键盘会压缩可视区域，
    // 取景界面会被挤到屏幕下半部（看着就像“相机跑到手机底部”）
    dismissKeyboard();

    buildUI();
    ui.title.textContent = opts.title || (opts.mode === 'photo' ? '拍照入库' : '扫码');
    if (ui.shoot) ui.shoot.style.display = 'none';
    ui.mask.classList.add('show');
    setTimeout(dismissKeyboard, 120);   // 部分机型第一次 blur 不生效，再补一刀
    setStatus('正在启动摄像头…');
    state.active = true;

    var video = ui.video;
    var detector = null;
    var stream = null;

    return createDetector().then(function (d) {
      detector = d;
      if (!detector && !global.zbarWasm) return ensureZbar();
      return null;
    }).then(function () {
      if (!detector && !global.zbarWasm) return ensureZXing();
      return null;
    }).then(function () {
      if (!detector && !global.zbarWasm && !(global.ZXing && global.ZXing.BrowserMultiFormatReader)) {
        throw new Error('条码解码引擎加载失败');
      }
      // 热复用：上次关闭不到 warmMs 且流还活着 → 直接用，秒开
      if (isStreamLive(state.stream)) {
        setStatus('摄像头已就绪');
        return state.stream;
      }
      return navigator.mediaDevices.getUserMedia({
        video: { facingMode: { ideal: 'environment' }, width: { ideal: 1920 }, height: { ideal: 1080 } },
        audio: false
      }).then(function (s) {
        state.stream = s;
        return s;
      });
    }).then(function (s) {
      stream = s;
      state.stream = s;
      if (video.srcObject !== s) video.srcObject = s;
      return video.play().then(function () { return s; });
    }).then(function (s) {
      // 连续对焦：安卓上对扫码速度影响很大（不支持就忽略）
      try {
        var track = s.getVideoTracks()[0];
        var caps2 = track.getCapabilities ? track.getCapabilities() : {};
        if (caps2 && caps2.focusMode && caps2.focusMode.indexOf('continuous') >= 0) {
          track.applyConstraints({ advanced: [{ focusMode: 'continuous' }] });
        }
        // 手电筒（Android Chrome 支持；iOS 不支持就不显示按钮）
        if (caps2 && caps2.torch) {
          state.torchTrack = track;
          state.torchOn = false;
          syncTorchBtn();
          ui.torch.style.display = '';
          ui.torch.onclick = function () { toggleTorch(); };
        } else if (ui.torch) {
          ui.torch.style.display = 'none';
        }
      } catch (e) {}
      // 拍照模式：只开预览 + 快门按钮（不跑连续解码）
      if (opts.mode === 'photo') {
        photoMode(video, opts);
        return;
      }
      if (!detector && !global.zbarWasm) {
        setStatus('使用 ZXing 解码');
        state.reader = new global.ZXing.BrowserMultiFormatReader(zxHints());
        return state.reader.decodeFromConstraints(
          { video: { facingMode: 'environment' }, audio: false }, video,
          function (r) { if (r && state.active) emit(r.getText(), opts, video); }
        );
      }
      return startLoop(video, detector, opts);
    }).catch(function (e) {
      var msg = e && e.name === 'NotAllowedError' ? '摄像头权限被拒绝，请在浏览器里允许后重试'
        : e && e.name === 'NotFoundError' ? '没有找到可用摄像头'
        : ((e && e.message) || '未知错误');
      setStatus(msg);
      if (opts.onError) opts.onError(msg);
      else if (opts.toast) opts.toast('无法打开摄像头：' + msg);
      // 出错后自动收起遮罩（2.4 秒），避免用户以为卡死
      setTimeout(function () { if (state.active) close(); }, 2400);
    });
  }

  /** 扫到码：opts.captureFrame=true 时额外把当前视频帧截成 JPEG 一起回传 */
  function emit(code, opts, video) {
    if (!state.active) return;
    var done = function (blob) {
      close();
      if (opts.onCode) opts.onCode(code, blob || null);
    };
    if (opts.captureFrame && video) {
      frameBlob(video, opts.frameMaxSide, opts.frameQuality).then(done, function () { done(null); });
    } else {
      done(null);
    }
  }

  function startLoop(video, detector, opts) {
    var canvas = document.createElement('canvas');
    var ctx = canvas.getContext('2d', { willReadFrequently: true });
    var engine = detector ? 'detector' : 'zbar';
    var busy = false, lastTick = 0, frames = 0, fails = 0, schedule = null;
    var startedAt = Date.now();

    /** 状态栏文案：6 秒没扫到就换成具体建议 */
    function loopHint(prefix) {
      var slow = (Date.now() - startedAt) > 6000;
      return prefix + ' · ' + (slow
        ? '还没扫到：靠近一点 / 开右上角手电 / 把条码横向放进绿框'
        : '已扫 ' + frames + ' 帧，请把条码横向放进绿框');
    }

    /** band = 中间 55% 高度横带（不降采样）；full = 整幅 960 宽；rot90 = 转 90° */
    function drawFrame(mode) {
      var vw = video.videoWidth, vh = video.videoHeight;
      if (!vw || !vh) return null;
      if (mode === 'band') {
        var sh = Math.round(vh * 0.65), sy = Math.round((vh - sh) / 2);
        var s1 = Math.min(1, 1280 / vw);
        canvas.width = Math.max(1, Math.round(vw * s1));
        canvas.height = Math.max(1, Math.round(sh * s1));
        ctx.drawImage(video, 0, sy, vw, sh, 0, 0, canvas.width, canvas.height);
      } else if (mode === 'rot90') {
        var s2 = Math.min(1, 720 / Math.max(vw, vh));
        canvas.width = Math.max(1, Math.round(vh * s2));
        canvas.height = Math.max(1, Math.round(vw * s2));
        ctx.translate(canvas.width / 2, canvas.height / 2);
        ctx.rotate(Math.PI / 2);
        ctx.drawImage(video, -vw * s2 / 2, -vh * s2 / 2, vw * s2, vh * s2);
      } else {
        var s3 = Math.min(1, 1280 / vw);
        canvas.width = Math.max(1, Math.round(vw * s3));
        canvas.height = Math.max(1, Math.round(vh * s3));
        ctx.drawImage(video, 0, 0, vw, vh, 0, 0, canvas.width, canvas.height);
      }
      return canvas;
    }

    function detectOnce() {
      if (!state.active) return;
      if (busy || video.readyState < 2) { schedule(); return; }
      busy = true;
      var task;
      if (engine === 'detector') {
        task = detector.detect(video).then(function (codes) {
          var code = (codes && codes.length) ? codes[0].rawValue : null;
          if (code || !global.zbarWasm || frames % 3 !== 0) return code;
          var cv = drawFrame(frames % 12 === 9 ? 'rot90' : 'band');
          return cv ? zbarCanvas(cv) : null;
        });
      } else {
        var mode = frames % 12 === 11 ? 'rot90' : (frames % 4 === 3 ? 'full' : 'band');
        var cv2 = drawFrame(mode);
        task = cv2 ? zbarCanvas(cv2) : Promise.resolve(null);
      }
      task.then(function (code) {
        frames++;
        busy = false;
        if (code) { emit(code, opts, video); return; }
        if (engine === 'detector') {
          fails++;
          if (fails >= 90 && global.zbarWasm) {
            engine = 'zbar'; fails = 0;
            setStatus('系统检测未命中，已切换 zbar');
          }
        }
        if (frames % 10 === 0) {
          setStatus(loopHint(engine === 'detector' ? '系统检测' : 'zbar 解码'));
        }
        schedule();
      }).catch(function () {
        fails++;
        busy = false;
        if (engine === 'detector' && fails >= 3 && global.zbarWasm) {
          engine = 'zbar'; fails = 0;
          setStatus('系统检测不可用，已切换 zbar');
        }
        schedule();
      });
    }

    schedule = function () {
      if (!state.active) return;
      var gap = engine === 'detector' ? 60 : 90;
      if (video.requestVideoFrameCallback) {
        state.vfcId = video.requestVideoFrameCallback(function () {
          var now = performance.now();
          if (now - lastTick < gap) { schedule(); return; }
          lastTick = now;
          detectOnce();
        });
      } else {
        state.timer = setTimeout(detectOnce, engine === 'detector' ? 100 : 150);
      }
    };

    setStatus(loopHint(engine === 'detector' ? '系统检测' : 'zbar 解码'));
    schedule();
  }

  // ==================== 提示音（无需音频文件，WebAudio 现场合成） ====================

  var audioCtx = null;

  function ensureAudio() {
    if (!audioCtx) {
      var C = global.AudioContext || global.webkitAudioContext;
      if (!C) return null;
      try { audioCtx = new C({ latencyHint: 'interactive' }); }
      catch (e) { try { audioCtx = new C(); } catch (e2) { return null; } }
    }
    if (audioCtx.state === 'suspended' && audioCtx.resume) {
      try { audioCtx.resume(); } catch (e) {}
    }
    return audioCtx;
  }

  /**
   * 一个音（全部用绝对时间排好，不用 setTimeout 串，音准不抖）
   * o = { freq, at, dur, vol, type, sweepTo, vib, vibDepth }
   */
  function tone(ctx, o) {
    var osc = ctx.createOscillator();
    var gain = ctx.createGain();
    osc.type = o.type || 'sine';
    osc.frequency.setValueAtTime(o.freq, o.at);
    if (o.sweepTo) osc.frequency.exponentialRampToValueAtTime(o.sweepTo, o.at + o.dur);
    gain.gain.setValueAtTime(0.0001, o.at);
    gain.gain.exponentialRampToValueAtTime(o.vol || 0.12, o.at + 0.012);
    gain.gain.exponentialRampToValueAtTime(0.0001, o.at + o.dur);
    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start(o.at);
    osc.stop(o.at + o.dur + 0.03);
    // 颤音（“叹气”那种发抖的效果）
    if (o.vib) {
      var lfo = ctx.createOscillator();
      var depth = ctx.createGain();
      lfo.frequency.value = o.vib;
      depth.gain.value = o.vibDepth || 10;
      lfo.connect(depth);
      depth.connect(osc.frequency);
      lfo.start(o.at);
      lfo.stop(o.at + o.dur + 0.05);
    }
  }

  function vibrate(pattern) {
    try { if (navigator.vibrate) navigator.vibrate(pattern); } catch (e) {}
  }

  /**
   * 操作提示音（手机需先有点击/扫码等用户手势，扫码场景天然满足）。
   *   'ok'  入库成功：660/880/1176Hz 三短音（节奏感强）+ 短震 40ms
   *   'dup' 重复入库：与 'ok' 同一个音，但震动改成两下短震（听不出差别、手感不同）
   *   'err' 未匹配：420→150Hz 下滑 0.5s 带颤音（“唉～”）+ 长震
   */
  function sound(kind) {
    var ctx = ensureAudio();
    var t0 = ctx ? ctx.currentTime + 0.02 : 0;
    if (kind === 'err') {
      if (ctx) {
        tone(ctx, { freq: 420, at: t0, dur: 0.5, vol: 0.15, type: 'triangle', sweepTo: 150, vib: 6, vibDepth: 14 });
      }
      vibrate([80, 50, 120]);
      return;
    }
    // ok / dup 共用同一个三短音
    if (ctx) {
      tone(ctx, { freq: 660, at: t0, dur: 0.07, vol: 0.14, type: 'triangle' });
      tone(ctx, { freq: 880, at: t0 + 0.07, dur: 0.07, vol: 0.14, type: 'triangle' });
      tone(ctx, { freq: 1176, at: t0 + 0.14, dur: 0.12, vol: 0.14, type: 'triangle' });
    }
    vibrate(kind === 'dup' ? [30, 60, 30] : 40);
  }

  /**
   * 静默预热：只开摄像头、不显示界面，warmMs 后自动释放。
   * 用在「确定马上要扫码」的场景（例如切到扫码 Tab），可把首次打开的 1s 启动时间吃掉。
   */
  function warm() {
    if (isStreamLive(state.stream)) { clearWarm(); return Promise.resolve(true); }
    var caps = capabilities();
    if (!caps.secure || !caps.camera) return Promise.resolve(false);
    return navigator.mediaDevices.getUserMedia({
      video: { facingMode: { ideal: 'environment' }, width: { ideal: 1920 }, height: { ideal: 1080 } },
      audio: false
    }).then(function (s) {
      state.stream = s;
      scheduleWarmStop();
      return true;
    }, function () { return false; });
  }

  /**
   * 拍照模式：取景预览 + 快门；打开后自动拍一张，没识别到再手动按快门。
   * 关闭后同样“保温”，所以连续「拍照 → 入库 → 拍照」第二次起秒开。
   */
  function photoMode(video, opts) {
    if (ui.shoot) ui.shoot.style.display = '';
    setStatus('对准条码，正在自动拍一张…');
    var busy = false;

    function grab() {
      if (!state.active || busy) return;
      busy = true;
      setStatus('识别中…');
      frameBlob(video, opts.frameMaxSide || 1920, opts.frameQuality || 0.85).then(function (blob) {
        if (!blob) { busy = false; setStatus('拍不到画面，请重试'); return null; }
        return decodeFile(blob).then(function (code) {
          busy = false;
          if (code) {
            if (ui && ui.shoot) ui.shoot.style.display = 'none';
            close();   // 保温：流留着，下次秒开
            if (opts.onCode) opts.onCode(code, blob);
          } else {
            setStatus('没识别到条码，请靠近/正对再按一次快门');
            if (opts.onMiss) opts.onMiss();
          }
        });
      }).catch(function () { busy = false; setStatus('识别失败，请重试'); });
    }

    if (ui.shoot) ui.shoot.onclick = grab;

    // 等取景画面就绪后自动拍一张（最多等 2.4 秒）
    var tries = 0;
    (function auto() {
      if (!state.active) return;
      if (video.readyState >= 2 && video.videoWidth) {
        setTimeout(function () { if (state.active) grab(); }, 150);
      } else if (tries++ < 40) {
        setTimeout(auto, 60);
      } else {
        setStatus('摄像头没出画面，请点快门重试');
      }
    })();
  }

  /**
   * 页面内拍照（复用同一路摄像头，可保温）：opts = { onCode(code, blob), onMiss, onError, title }
   * blob = 取景帧的 JPEG（直接当留证图用）
   */
  function shoot(opts) {
    opts = opts || {};
    opts.mode = 'photo';
    return open(opts);
  }

  /**
   * 关闭取景框。
   * 默认「保温」：摄像头流不立即停，warmMs（默认 10 秒）内再次扫直接复用 → 秒开；
   * 传 true 或页面已切后台则立刻停流（省电）。
   */
  function close(noWarm) {
    var wasActive = state.active;
    state.active = false;
    if (state.timer) { clearTimeout(state.timer); state.timer = null; }
    var video = ui ? ui.video : null;
    if (state.vfcId && video && video.cancelVideoFrameCallback) {
      try { video.cancelVideoFrameCallback(state.vfcId); } catch (e) {}
    }
    state.vfcId = 0;
    if (state.reader) { try { state.reader.reset(); } catch (e) {} state.reader = null; }
    // 手电关掉（省电），流本身先留着
    if (state.torchOn && state.torchTrack) {
      try { state.torchTrack.applyConstraints({ advanced: [{ torch: false }] }); } catch (e) {}
    }
    state.torchOn = false;
    if (ui) {
      ui.mask.classList.remove('show');
      setStatus('');
      if (ui.shoot) ui.shoot.style.display = 'none';
      if (ui.torch) { ui.torch.classList.remove('on'); ui.torch.style.display = 'none'; }
      // 只暂停解码，不断流：再打开时 play() 即可，不用重新 getUsermedia
      if (video) { try { video.pause(); } catch (e) {} }
    }
    if (noWarm || document.hidden || !isStreamLive(state.stream)) stopStream();
    else scheduleWarmStop();
    if (wasActive && ui) { /* onClose 回调可在此扩展 */ }
  }

  // 页面切到后台 / 手机锁屏时立刻停摄像头（省电，避免“摄像头一直被占用”）
  document.addEventListener('visibilitychange', function () {
    if (document.hidden && (state.active || state.stream)) close(true);
  });
  // 离开/关闭页面也立刻释放（保温中的流不会自己消失）
  document.addEventListener('pagehide', function () {
    if (state.stream) stopStream();
  });

  global.Scan = {
    version: '1.6.1',
    /** 依赖库目录（默认 /kuaidi/，里面放 zbar-wasm.js、zxing.js） */
    setLibBase: function (base) { if (base) LIB_BASE = base.charAt(base.length - 1) === '/' ? base : base + '/'; },
    capabilities: capabilities,
    decodeFile: decodeFile,
    compress: compress,
    pickImage: pickImage,
    open: open,
    /** 页面内拍照（复用摄像头、可保温），扫不出就让用户按快门重拍 */
    shoot: shoot,
    close: close,
    sound: sound,
    /** 静默预热摄像头（不显示界面，warmMs 后自动释放） */
    warm: warm,
    /** 设置关闭后保持摄像头的时间（ms，0 = 立即关；默认 10000） */
    setWarm: function (ms) { warmMs = Math.max(0, Number(ms) || 0); },
    /** 当前是否持有可复用的摄像头流（保温中） */
    isWarm: function () { return isStreamLive(state.stream); },
    isOpen: function () { return state.active; }
  };
})(window);
