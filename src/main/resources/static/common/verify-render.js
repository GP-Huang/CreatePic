/**
 * 验证码链接「代请求」结果的统一渲染（取号页 / 跟单页 / 库管页 / WC / 改单后台共用）。
 *
 * 后端接口统一返回 { ok, data: { status, isHtml, body } }：
 *   - isHtml = true  → 弹窗里用 <iframe src="原链接"> 加载（与直接访问完全一致：
 *                      JS 会执行、相对请求 / Cookie / localStorage 都正常）
 *                      ⚠ 不能用 srcdoc：页面脚本不会执行、相对请求会打到我们自己的域名上
 *   - isHtml = false → 纯文本显示（例如接口只返回一串验证码）
 *
 * @param el   容器元素（一般是弹窗里的 <pre>）
 * @param data 后端返回的 { status, isHtml, body }
 * @param url  验证码链接原文（网页模式拿它做 iframe src；不传则退回 srcdoc 兜底）
 */
var VERIFY_LOAD_TIMEOUT = 4000;   // iframe 多久没 load 就认为嵌不进来

/** 打开新窗口；被浏览器拦截返回 false（noopener 会让 window.open 恒返回 null，所以不用它） */
function openVerifyWindow(url) {
  try {
    var w = window.open(url, '_blank');
    if (!w) return false;
    try { w.opener = null; } catch (e) { /* 跨域时写不了，忽略 */ }
    return true;
  } catch (e) {
    return false;
  }
}

function renderVerifyResult(el, data, url) {
  if (!el) return;
  var isHtml = !!(data && data.isHtml && data.body);

  // 复位上一次留下的超时任务（同一容器重复打开）
  if (el.__verifyTimer) { clearTimeout(el.__verifyTimer); el.__verifyTimer = 0; }

  // 复位（同一容器可能上一次是网页）
  el.style.whiteSpace = isHtml ? 'normal' : 'pre-wrap';
  el.style.padding = isHtml ? '0' : '12px';
  el.textContent = '';

  // 网页模式把弹窗放宽一点，文本模式还原
  var box = el.closest ? (el.closest('.box') || el.closest('.modal-card')) : null;
  if (box) box.style.maxWidth = isHtml ? '720px' : '';

  if (!isHtml) {
    el.textContent = (data && data.body) || '（空）';
    return;
  }

  var f = document.createElement('iframe');
  // allow-same-origin：站点自身脚本 / 相对请求 / Cookie 正常；
  // allow-storage-access-by-user-activation：站点是第三方 Cookie 场景时，用户点击后可申请存储权限
  f.setAttribute('sandbox', 'allow-scripts allow-same-origin allow-forms allow-popups ' +
    'allow-popups-to-escape-sandbox allow-storage-access-by-user-activation');
  f.style.cssText = 'display:block;width:100%;height:60vh;border:0;border-radius:10px;background:#fff';
  var loaded = false;
  f.addEventListener('load', function () { loaded = true; });
  if (url) {
    f.src = url;                                  // ← 首选：行为与直接访问一致
  } else {
    f.srcdoc = data.body;                         // 没有原链接时的兜底（纯静态页才有效）
  }

  // 提示 + 按钮固定在弹窗顶部（iframe 前面），避免用户不往下滚就看不到
  var tip = null, btn = null, opened = false;
  if (url) {
    var bar = document.createElement('div');
    bar.style.cssText = 'display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin:0 0 8px';

    tip = document.createElement('span');
    tip.style.cssText = 'font-size:12px;color:#6b7186';
    tip.textContent = '如果下方空白或一直加载，请点右侧按钮。';

    btn = document.createElement('button');
    btn.type = 'button';
    btn.textContent = '在新窗口打开';
    btn.style.cssText = 'border:1px solid #e8eaf6;background:#fff;color:#5b6ef5;' +
      'border-radius:8px;padding:5px 12px;font-size:12px;font-weight:700;cursor:pointer';
    btn.onclick = function () { opened = true; openVerifyWindow(url); };

    bar.appendChild(tip);
    bar.appendChild(btn);
    el.appendChild(bar);
  }
  el.appendChild(f);

  if (url) {
    // 嵌不进来时自动开一个新页面；开不了就引导人工点击
    el.__verifyTimer = setTimeout(function () {
      el.__verifyTimer = 0;
      if (loaded || opened) return;
      if (!document.body.contains(f)) return;     // 弹窗已关闭，别再开窗口
      if (openVerifyWindow(url)) {
        opened = true;
        tip.textContent = '页面无法嵌入，已自动在新窗口打开。';
        return;
      }
      // 自动打开失败（多为浏览器拦截弹窗）→ 让人工打开
      tip.style.color = '#c0172b';
      tip.textContent = '页面无法嵌入，自动打开也被浏览器拦截了，请点右侧按钮手动打开。';
      btn.textContent = '手动打开验证码页';
      btn.style.cssText = 'border:1px solid #c0172b;background:#c0172b;color:#fff;' +
        'border-radius:8px;padding:6px 16px;font-size:12px;font-weight:700;cursor:pointer';
    }, VERIFY_LOAD_TIMEOUT);
  }
}

/** 纯文本 / 错误提示（走同一容器，自动复位） */
function renderVerifyText(el, text) {
  renderVerifyResult(el, { isHtml: false, body: text || '（空）' });
}
