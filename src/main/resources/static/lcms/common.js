// 乐诚管理系统公共工具：导航、API 请求、toast、html 转义
const API_BASE = '/api/lcms';

async function apiGet(path) {
  const r = await fetch(path);
  return r.json();
}

async function apiPost(path, body) {
  const r = await fetch(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body || {})
  });
  return r.json();
}

async function apiForm(path, formData) {
  const r = await fetch(path, { method: 'POST', body: formData });
  return r.json();
}

let toastTimer = null;
function toast(msg, ok = true) {
  let el = document.getElementById('toast');
  if (!el) {
    el = document.createElement('div');
    el.id = 'toast';
    el.className = 'toast';
    document.body.appendChild(el);
  }
  el.textContent = msg;
  el.className = 'toast show ' + (ok ? 'ok' : 'err');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { el.className = 'toast'; }, 2200);
}

function esc(s) {
  return String(s ?? '').replace(/[&<>"']/g, c => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
  }[c]));
}

/** 导航配置（SQL 入口是否显示）：由后端读环境变量 SHOW_SQL 决定，页面加载后缓存一次 */
let _navFlags = null;

function renderNav(active) {
  const pages = [
    { key: 'index', href: '/lcms/index.html', name: '工作台', icon: '🏠' },
    { key: 'account', href: '/lcms/account.html', name: '账号', icon: '📱' },
    { key: 'wc', href: '/lcms/wc.html', name: 'WC', icon: '💬' },
    { key: 'order', href: '/lcms/order.html', name: '订单', icon: '📦' },
    { key: 'miss', href: '/lcms/miss.html', name: '异常快递', icon: '⚠️' },
    { key: 'rebate', href: '/lcms/rebate.html', name: '返利', icon: '📈' },
    { key: 'person', href: '/lcms/person.html', name: '人员', icon: '👥' },
    { key: 'status', href: '/lcms/status.html', name: '状态', icon: '🏷️' },
    { key: 'delay', href: '/lcms/delay.html', name: '时间配置', icon: '⏱️' },
    { key: 'roomctrl', href: '/lcms/roomctrl.html', name: '房间管理', icon: '🏘️' },
    { key: 'sql', href: '/lcms/sql.html', name: 'SQL', icon: '🗄️' }
  ];
  const el = document.getElementById('nav');
  if (!el) return;

  const draw = (showSql) => {
    el.innerHTML =
      '<div class="topbar"><div class="topbar-inner">' +
      '<span class="logo">乐</span>' +
      '<div><div class="title">乐诚管理系统</div></div>' +
      '<div class="nav-tabs">' +
      pages.filter(p => p.key !== 'sql' || showSql).map(p =>
        '<a class="nav-tab' + (p.key === active ? ' active' : '') + '" href="' + p.href + '">' + p.icon + ' ' + p.name + '</a>'
      ).join('') +
      '</div></div></div>';
  };

  // 已拿到配置：直接按配置画
  if (_navFlags) { draw(_navFlags.showSql); return; }
  // 首次：先按「不显示 SQL」画（默认关闭），拿到配置后再补上
  draw(false);
  apiGet(API_BASE + '/nav-config').then(r => {
    const showSql = !!(r && r.ok && r.data && r.data.showSql);
    _navFlags = { showSql: showSql };
    if (showSql) draw(true);
  }).catch(() => { _navFlags = { showSql: false }; });
}

/* ==================== 剪贴板 / 快递单号（各页共用） ==================== */
/** 复制文本：优先 clipboard API，失败退回 textarea + execCommand */
function lcmsCopy(text) {
  const t = String(text == null ? '' : text);
  if (!t) return false;
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(t);
      return true;
    }
  } catch (_) {}
  try {
    const ta = document.createElement('textarea');
    ta.value = t;
    ta.style.position = 'fixed';
    ta.style.opacity = '0';
    document.body.appendChild(ta);
    ta.select();
    document.execCommand('copy');
    document.body.removeChild(ta);
    return true;
  } catch (_) { return false; }
}

/** 复制按钮：单号放在 data-no 上（避免把「复制」两个字也带进去） */
function copyTrackNo(btn) {
  const no = btn ? btn.dataset.no : '';
  if (!no) return;
  const ok = lcmsCopy(no);
  toast(ok ? '已复制' : '复制失败，请手动选择复制', ok);
}

/**
 * 快递单号查询：新窗口打开百度搜索（百度结果页自带「物流追踪」卡片）。
 * 与跟单页 follower.html 的行为一致；弹窗被拦时退化为当前页跳转。
 */
function openTrackSearch(no) {
  const n = String(no == null ? '' : no).trim();
  if (!n) return;
  const url = 'https://www.baidu.com/s?ie=utf-8&wd=' + encodeURIComponent(n);
  const w = window.open(url, '_blank');
  if (!w) { location.href = url; }
}

function openModal(id) { document.getElementById(id).classList.add('show'); }
function closeModal(id) { document.getElementById(id).classList.remove('show'); }

/* 弹窗关闭规则：点遮罩/空白处**不再自动关闭**（填到一半误触会丢数据），
   统一在每个弹窗右上角自动加一个「×」，想关就点叉或点取消。
   已有自带关闭按钮（.ap-x / .m-x）的弹窗不重复加。 */
function lcmsAddCloseX(m) {
  if (!m || !m.querySelector) return;
  const card = m.querySelector('.modal-card');
  if (!card) return;
  if (card.querySelector('.m-x, .ap-x')) return;
  const b = document.createElement('button');
  b.type = 'button';
  b.className = 'm-x';
  b.title = '关闭';
  b.textContent = '×';
  b.addEventListener('click', () => m.classList.remove('show'));
  card.insertBefore(b, card.firstChild);
}
document.querySelectorAll('.modal').forEach(lcmsAddCloseX);
new MutationObserver(list => {
  list.forEach(mu => mu.addedNodes.forEach(n => {
    if (n.nodeType !== 1) return;
    if (n.classList && n.classList.contains('modal')) { lcmsAddCloseX(n); return; }
    // 只在容器级节点上找子弹窗（避免表格重渲染时每行都扫一遍）
    if (n.tagName === 'DIV' || n.tagName === 'BODY') {
      n.querySelectorAll('.modal').forEach(lcmsAddCloseX);
    }
  }));
}).observe(document.body, { childList: true, subtree: true });

/* ==================== 长文本单元格：点击看全文（各页共用） ==================== */
function lcmsShowFullText(text) {
  let m = document.getElementById('lcmsFullModal');
  if (!m) {
    m = document.createElement('div');
    m.id = 'lcmsFullModal';
    m.className = 'modal';
    m.innerHTML =
      '<div class="modal-card" style="max-width:520px">' +
        '<h3>完整内容</h3>' +
        '<div id="lcmsFullBody" style="white-space:pre-wrap;word-break:break-all;background:#f7f8fc;border-radius:10px;padding:12px;font-size:14px;line-height:1.7;margin:10px 0 12px"></div>' +
        '<div class="btn-row" style="margin-top:0">' +
          '<button class="btn ghost" onclick="lcmsCopyFull()">复制</button>' +
          '<button class="btn" onclick="closeModal(\'lcmsFullModal\')">关闭</button>' +
        '</div>' +
      '</div>';
    document.body.appendChild(m);
  }
  document.getElementById('lcmsFullBody').textContent = text;
  m.classList.add('show');
}

function lcmsCopyFull() {
  const t = document.getElementById('lcmsFullBody').textContent;
  if (navigator.clipboard) navigator.clipboard.writeText(t);
  toast('已复制');
}

/* ==================== 列表底部固定横向滚动条（各页共用） ==================== */
/**
 * 表格横向太宽时，在屏幕底部固定一条横向滚动条，不用滚到表格最后一行才能拖。
 * 与表格滚动容器（一般是 .table-wrap）双向同步；表格重渲染会自动重新对齐。
 *
 * 用法（DOM 就绪后调用一次即可）：
 *   LcmsHBar.bind(document.querySelector('.table-wrap'));
 */
const LcmsHBar = (function () {
  let el = null;        // 固定底栏
  let inner = null;     // 撑宽度的内层（宽度 = 表格 scrollWidth）
  let wrap = null;      // 被同步的横向滚动容器
  let syncing = false;  // 防止双向同步互相触发
  let raf = null;

  function ensure() {
    if (el) return;
    el = document.createElement('div');
    el.className = 'list-hbar';
    el.innerHTML = '<div></div>';
    inner = el.firstChild;
    document.body.appendChild(el);
    el.addEventListener('scroll', () => {
      if (syncing || !wrap) return;
      syncing = true;
      wrap.scrollLeft = el.scrollLeft;
      syncing = false;
    });
  }

  /** 根据是否真的横向溢出决定显隐，并对齐宽度与当前滚动位置 */
  function sync() {
    ensure();
    if (!wrap) {
      el.style.display = 'none';
      document.body.classList.remove('has-hbar');
      return;
    }
    const need = wrap.scrollWidth > wrap.clientWidth + 2;
    el.style.display = need ? 'block' : 'none';
    document.body.classList.toggle('has-hbar', need);
    if (need) {
      inner.style.width = wrap.scrollWidth + 'px';
      el.scrollLeft = wrap.scrollLeft;
    } else {
      inner.style.width = '0px';
    }
  }

  function schedule() {
    if (raf) return;
    raf = requestAnimationFrame(() => { raf = null; sync(); });
  }

  function bind(w) {
    ensure();
    if (wrap !== w) {
      wrap = w || null;
      if (wrap) {
        wrap.addEventListener('scroll', () => {
          if (syncing) return;
          syncing = true;
          el.scrollLeft = wrap.scrollLeft;
          syncing = false;
        });
        // 行数/列数变化（翻页、筛选、显示字段）后自动重新同步
        new MutationObserver(schedule).observe(wrap, { childList: true, subtree: true });
      }
    }
    schedule();
  }

  window.addEventListener('resize', schedule);
  return { bind: bind, sync: sync };
})();

/* ==================== 表格行点击选中（加深显示，各页共用） ==================== */
/**
 * 单选：点一行选中（加深 + 左侧色条），再点同一行取消；点其它行自动切换。
 * 用法：LcmsRowSelect.bind(document.querySelector('.acct-table'));
 */
const LcmsRowSelect = (function () {
  const bound = new WeakSet();
  function bind(table) {
    if (!table || bound.has(table)) return;
    bound.add(table);
    table.addEventListener('click', e => {
      const tr = e.target && e.target.closest ? e.target.closest('tbody tr') : null;
      if (!tr || !table.contains(tr)) return;
      const was = tr.classList.contains('selected');
      table.querySelectorAll('tbody tr.selected').forEach(r => r.classList.remove('selected'));
      if (!was) tr.classList.add('selected');
    });
  }
  return { bind: bind };
})();

/* ==================== 通用「选择导出字段」弹窗 ==================== */

/**
 * 弹出字段选择框，返回 Promise<string[]|null>（null = 用户取消）。
 *
 * @param {string} table 表名（后端 ExportMetaService 白名单）
 * @param {object} opt   { title: '选择导出字段' }
 *
 * 用法：
 *   const cols = await pickExportColumns('lcms_order');
 *   if (!cols) return;
 *   fetch('/api/lcms/order/export', { method:'POST', ..., body: JSON.stringify({...filters, columns: cols}) })
 *
 * 特性：默认全选；用 localStorage 记住上次选择；单列只显示中文名。
 */
async function pickExportColumns(table, opt) {
  const options = opt || {};
  let cols = [];
  try {
    const r = await apiGet(API_BASE + '/export/columns?table=' + encodeURIComponent(table));
    if (!r.ok) { toast(r.msg || '获取导出字段失败', false); return null; }
    cols = (r.data && r.data.columns) || [];
  } catch (e) {
    toast('获取导出字段失败：' + e.message, false);
    return null;
  }
  if (!cols.length) { toast('没有可导出的字段', false); return null; }

  const storeKey = 'lcms.export.' + table + '.columns';
  let saved = [];
  try { saved = JSON.parse(localStorage.getItem(storeKey) || '[]') || []; } catch (e) { saved = []; }
  const validSaved = saved.filter(c => cols.some(x => x.column === c));
  const checked = validSaved.length ? new Set(validSaved) : new Set(cols.map(c => c.column));

  ensureExportModal();
  document.getElementById('lcmsExpTitle').textContent = options.title || '选择导出字段';
  const box = document.getElementById('lcmsExpFields');
  box.innerHTML = cols.map(c =>
    '<label class="lcms-exp-field" title="' + esc(c.label) + '">' +
      '<input type="checkbox" data-col="' + esc(c.column) + '"' + (checked.has(c.column) ? ' checked' : '') + '>' +
      '<span class="lb">' + esc(c.label) + '</span>' +
    '</label>'
  ).join('');

  const updateSub = () => {
    const n = box.querySelectorAll('input[type=checkbox]:checked').length;
    document.getElementById('lcmsExpSub').textContent = '共 ' + cols.length + ' 个字段，已选 ' + n + ' 个';
  };
  updateSub();
  box.onchange = updateSub;
  document.getElementById('lcmsExpAll').onclick = () => {
    box.querySelectorAll('input[type=checkbox]').forEach(cb => { cb.checked = true; });
    updateSub();
  };
  document.getElementById('lcmsExpNone').onclick = () => {
    box.querySelectorAll('input[type=checkbox]').forEach(cb => { cb.checked = false; });
    updateSub();
  };

  return new Promise(resolve => {
    const cancelBtn = document.getElementById('lcmsExpCancel');
    const okBtn = document.getElementById('lcmsExpOk');
    const done = (val) => {
      cancelBtn.onclick = null;
      okBtn.onclick = null;
      closeModal('lcmsExportModal');
      resolve(val);
    };
    cancelBtn.onclick = () => done(null);
    okBtn.onclick = () => {
      const picked = Array.from(box.querySelectorAll('input[type=checkbox]:checked')).map(cb => cb.dataset.col);
      if (!picked.length) { toast('请至少选择一个字段', false); return; }
      try { localStorage.setItem(storeKey, JSON.stringify(picked)); } catch (e) {}
      done(picked);
    };
    openModal('lcmsExportModal');
  });
}

/** 首次调用时注入弹窗 DOM 与样式 */
function ensureExportModal() {
  if (document.getElementById('lcmsExportModal')) return;
  const style = document.createElement('style');
  style.textContent =
    '.lcms-exp-tools{display:flex;gap:8px;margin:0 0 10px}' +
    '.lcms-exp-tools .btn{flex:0 0 auto}' +
    '.lcms-exp-fields{display:grid;grid-template-columns:1fr;gap:2px;max-height:46vh;overflow-y:auto;' +
    'border:1px solid #eef0f5;border-radius:10px;padding:10px 12px}' +
    // 注意：全局 style.css 有 label{display:block;font-weight:700;margin:10px 0 6px} 与 input{width:100%}，
    // checkbox 若撑满整行会把后面的文字挤成 0 宽（表现为只剩勾选框、文字空白），这里必须显式还原。
    '.lcms-exp-field{display:flex;align-items:center;gap:8px;margin:0;padding:6px 2px;font-size:13px;' +
    'font-weight:400;min-width:0;cursor:pointer}' +
    '.lcms-exp-field input[type=checkbox]{flex:0 0 auto;width:15px;height:15px;min-width:15px;padding:0;' +
    'margin:0;border-radius:4px;background:#fff}' +
    '.lcms-exp-field .lb{flex:1 1 auto;min-width:0;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;' +
    'font-weight:400}';
  document.head.appendChild(style);

  const div = document.createElement('div');
  div.className = 'modal';
  div.id = 'lcmsExportModal';
  div.innerHTML =
    '<div class="modal-card">' +
      '<h3 id="lcmsExpTitle">选择导出字段</h3>' +
      '<div class="sub2" id="lcmsExpSub"></div>' +
      '<div class="lcms-exp-tools">' +
        '<button class="btn ghost sm" id="lcmsExpAll" type="button">全选</button>' +
        '<button class="btn ghost sm" id="lcmsExpNone" type="button">全不选</button>' +
      '</div>' +
      '<div class="lcms-exp-fields" id="lcmsExpFields"></div>' +
      '<div class="btn-row">' +
        '<button class="btn ghost" id="lcmsExpCancel" type="button">取消</button>' +
        '<button class="btn" id="lcmsExpOk" type="button">导出</button>' +
      '</div>' +
    '</div>';
  document.body.appendChild(div);
}
