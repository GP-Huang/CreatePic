// 扫码识别模块：从图片 / 视频帧识别条码，返回编码文本。
// 识别优先级：浏览器原生 BarcodeDetector（系统/硬件，最快）→ zbar-wasm（ZBar C 库）→ ZXing（兜底）
(function (global) {
  const hasBarcodeDetector = ('BarcodeDetector' in global);
  const hasZbarWasm = !!global.zbarWasm;

  // 只认快递面单常见的码制：限定搜索范围能明显提速（全码制搜索要慢一个量级）
  const WANTED_FORMATS = ['code_128', 'code_39', 'code_93', 'codabar', 'ean_13', 'ean_8', 'itf', 'upc_a', 'upc_e', 'qr_code'];

  // 检测器/能力只查一次（getSupportedFormats 是异步的，缓存 Promise）
  let detectorPromise = null;

  /** 懒创建 BarcodeDetector：用系统声明的支持格式做交集，只找面单用得上的码制 */
  function createDetector() {
    if (detectorPromise) return detectorPromise;
    detectorPromise = (async () => {
      if (!hasBarcodeDetector) return null;
      try {
        let formats = null;
        if (global.BarcodeDetector.getSupportedFormats) {
          const sup = await global.BarcodeDetector.getSupportedFormats();
          const hit = WANTED_FORMATS.filter(f => sup.indexOf(f) >= 0);
          // 关键：系统检测器如果**不支持任何一维码**（很多安卓机上只有 qr_code），
          // 快递面单的条码永远扫不出来，又不会报错 → 直接不用它，让 zbar 上
          const ONE_D = ['code_128', 'code_39', 'code_93', 'codabar', 'ean_13', 'ean_8', 'itf', 'upc_a', 'upc_e'];
          const hasOneD = hit.some(f => ONE_D.indexOf(f) >= 0);
          if (!hasOneD) return null;
          formats = hit;
        }
        return formats ? new global.BarcodeDetector({ formats }) : new global.BarcodeDetector();
      } catch (e) {
        try { return new global.BarcodeDetector(); } catch (e2) { return null; }
      }
    })();
    return detectorPromise;
  }

  /** 用 zbar 扫一个 canvas，识别到返回文本 */
  async function zbarCanvas(canvas) {
    if (!hasZbarWasm) return null;
    const ctx = canvas.getContext('2d', { willReadFrequently: true });
    const symbols = await global.zbarWasm.scanImageData(ctx.getImageData(0, 0, canvas.width, canvas.height));
    return (symbols && symbols.length) ? symbols[0].decode() : null;
  }

  function zxHints() {
    const ZXing = global.ZXing;
    const h = new Map();
    h.set(ZXing.DecodeHintType.TRY_HARDER, true);
    h.set(ZXing.DecodeHintType.POSSIBLE_FORMATS, [
      ZXing.BarcodeFormat.CODE_128, ZXing.BarcodeFormat.CODE_39, ZXing.BarcodeFormat.CODE_93,
      ZXing.BarcodeFormat.EAN_13, ZXing.BarcodeFormat.EAN_8, ZXing.BarcodeFormat.ITF,
      ZXing.BarcodeFormat.CODABAR, ZXing.BarcodeFormat.UPC_A, ZXing.BarcodeFormat.UPC_E,
      ZXing.BarcodeFormat.QR_CODE, ZXing.BarcodeFormat.DATA_MATRIX
    ]);
    return h;
  }

  function loadImage(file) {
    return new Promise((resolve, reject) => {
      const url = URL.createObjectURL(file);
      const img = new Image();
      img.onload = () => { URL.revokeObjectURL(url); resolve(img); };
      img.onerror = () => { URL.revokeObjectURL(url); reject(new Error('图片加载失败')); };
      img.src = url;
    });
  }

  // 按角度旋转并等比缩小到 maxW 宽，用于识别竖排/横排条码
  function drawCanvas(img, rot, maxW) {
    const canvas = document.createElement('canvas');
    if (rot === 90 || rot === 270) {
      canvas.width = img.naturalHeight; canvas.height = img.naturalWidth;
    } else {
      canvas.width = img.naturalWidth; canvas.height = img.naturalHeight;
    }
    const ctx = canvas.getContext('2d', { willReadFrequently: true });
    ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, canvas.width, canvas.height);
    ctx.translate(canvas.width / 2, canvas.height / 2);
    ctx.rotate(rot * Math.PI / 180);
    ctx.drawImage(img, -img.naturalWidth / 2, -img.naturalHeight / 2);
    const scale = Math.min(1, maxW / canvas.width);
    if (scale < 1) {
      const c2 = document.createElement('canvas');
      c2.width = Math.max(1, Math.round(canvas.width * scale));
      c2.height = Math.max(1, Math.round(canvas.height * scale));
      const c2ctx = c2.getContext('2d', { willReadFrequently: true });
      c2ctx.fillStyle = '#fff'; c2ctx.fillRect(0, 0, c2.width, c2.height);
      c2ctx.drawImage(canvas, 0, 0, c2.width, c2.height);
      return c2;
    }
    return canvas;
  }

  class BarcodeScanner {
    static get hasBarcodeDetector() { return hasBarcodeDetector; }
    static get hasZbarWasm() { return hasZbarWasm; }
    static zxHints() { return zxHints(); }
    /** 供实时扫描复用：返回 BarcodeDetector 实例或 null */
    static createDetector() { return createDetector(); }
    /** 供实时扫描复用：扫一个 canvas（zbar） */
    static zbarCanvas(canvas) { return zbarCanvas(canvas); }

    // 从图片文件识别条码，识别到返回编码文本，识别不到返回 null
    static async decodeImage(file) {
      // 1) 原生检测器：直接用系统/硬件能力，通常比 wasm 快 5~20 倍
      const det = await createDetector();
      if (det) {
        try {
          const bitmap = await global.createImageBitmap(file);
          const codes = await det.detect(bitmap);
          if (codes && codes.length) return codes[0].rawValue;
        } catch (e) { /* 继续 */ }
      }
      const img = await loadImage(file);
      // 2) zbar-wasm：先原图（1600 宽）横排，再逐级降到 1000 试三个旋转（避免一上来就 4 张 1600 大图）
      if (hasZbarWasm) {
        try {
          for (const [rot, maxW] of [[0, 1600], [90, 1000], [270, 1000], [180, 1000]]) {
            const code = await zbarCanvas(drawCanvas(img, rot, maxW));
            if (code) return code;
          }
        } catch (e) { /* 继续 */ }
      }
      // 3) ZXing 兜底
      try {
        const reader = new global.ZXing.BrowserMultiFormatReader(zxHints());
        try {
          const result = await reader.decodeFromImageElement(img);
          return result ? result.getText() : null;
        } catch (e) {
          return null; // 没识别到条码，按「未识别」处理而不是报错
        } finally {
          try { reader.reset(); } catch (e) {}
        }
      } catch (e) {
        return null;
      }
    }
  }

  global.BarcodeScanner = BarcodeScanner;
})(window);
