/**
 * 列表「显示字段」配置（服务端存储，账号 / 订单 / WC 三个页面共用）
 *
 * 配置表 lcms_column_config：page + table_name + column_name + show_flag(1/0) + label
 * 页面加字段不用改这里：后端每次读取都会按 PRAGMA 自动补齐（默认显示）。
 *
 * 用法：
 *   await LcmsCols.load('account');                 // 拉配置（缓存）
 *   COLS_ALL = LcmsCols.merged('account', COLS);    // 页面定义 + 配置合并（含 show/label）
 *   LcmsCols.openModal('account', COLS_ALL, cb);    // 弹窗，保存后回调
 */
(function (global) {
  'use strict';

  const cache = {};   // page -> 服务端配置数组

  function api(path, opts) {
    return fetch(path, opts).then(r => r.json());
  }

  /** 拉取并缓存某页面的字段配置 */
  function load(page) {
    return api('/api/lcms/column-config?page=' + encodeURIComponent(page)).then(r => {
      if (!r || r.ok === false) throw new Error((r && r.msg) || '加载字段配置失败');
      cache[page] = r.data || [];
      return cache[page];
    });
  }

  /** accountNo → account_no */
  function toSnake(s) {
    return String(s || '').replace(/[A-Z]/g, c => '_' + c.toLowerCase());
  }

  /**
   * 页面定义 + 服务端配置合并成「按数据库列顺序」的列表。
   * 配置里有、页面没定义的列 → generic:true（通用文本渲染，保证全字段都能显示）。
   * 页面的合成列可以用 {key:'account', column:'account_id'} 指到真实列，从而保留原位置。
   */
  function merged(page, defs) {
    const cfg = cache[page] || [];
    const byKey = new Map();
    const byColumn = new Map();
    (defs || []).forEach(d => {
      byKey.set(d.key, d);
      byColumn.set(d.column || toSnake(d.key), d);
    });
    const used = new Set();
    const out = [];
    cfg.forEach(c => {
      let d = byKey.get(c.key);
      if (!d) d = byColumn.get(c.column);
      if (d) {
        used.add(d);
        out.push(Object.assign({}, d, {
          label: c.label || d.label || d.key,
          labelDb: c.label || d.label || d.key,
          show: c.show !== 0,
          column: c.column,
          generic: false
        }));
      } else {
        out.push({
          key: c.key, label: c.label || c.key, labelDb: c.label || c.key,
          column: c.column, show: c.show !== 0, text: true, generic: true,
          clip: true   // 通用列统一按“超长就省略 + 点击看全文”渲染
        });
      }
    });
    // 页面定义了但配置里没有的（一般不会出现）→ 末尾补上并显示
    (defs || []).forEach(d => {
      if (used.has(d)) return;
      out.push(Object.assign({}, d, {
        label: d.label || d.key, labelDb: d.label || d.key, show: true,
        column: d.column || toSnake(d.key), generic: false
      }));
    });
    return out;
  }

  function ensureModal() {
    if (document.getElementById('lcmsColModal')) return;
    // 弹窗是动态生成的，拖动相关样式只能内联注入，保证三页表现一致
    if (!document.getElementById('lcmsColStyle')) {
      const st = document.createElement('style');
      st.id = 'lcmsColStyle';
      st.textContent =
        '#lcmsColFields .col-row{display:flex;align-items:center;gap:8px;padding:4px 2px;border-radius:8px;}' +
        '#lcmsColFields .col-row.dragging{opacity:.45;background:#eef1ff;}' +
        '#lcmsColFields .col-grip{cursor:grab;color:#9aa0b4;font-size:15px;line-height:1;flex:0 0 auto;' +
          'padding:2px 4px;user-select:none;-webkit-user-select:none;}' +
        '#lcmsColFields .col-grip:active{cursor:grabbing;}' +
        '#lcmsColFields .col-mv{flex:0 0 auto;width:22px;height:22px;padding:0;line-height:1;font-size:11px;' +
          'border:1px solid var(--line,#e3e6f0);border-radius:6px;background:#fff;color:#7a8098;cursor:pointer;}' +
        '#lcmsColFields .col-mv:hover:not(:disabled){background:#f2f4fc;color:#4a4f66;}' +
        '#lcmsColFields .col-mv:disabled{opacity:.35;cursor:not-allowed;}';
      document.head.appendChild(st);
    }
    const div = document.createElement('div');
    div.className = 'modal';
    div.id = 'lcmsColModal';
    div.innerHTML =
      '<div class="modal-card" style="max-width:560px">' +
        '<h3>选择显示字段</h3>' +
        '<div class="sub2" id="lcmsColSub"></div>' +
        '<div style="font-size:11.5px;color:#9aa0b4;margin:-2px 0 10px">' +
          '按住左侧 ⠿ 拖动可调整列顺序（也可用 ↑ ↓ 按钮）；顺序对账号 / WC / 订单 三页各自保存' +
        '</div>' +
        '<div style="display:flex;gap:8px;margin:0 0 10px">' +
          '<button class="btn ghost sm" type="button" data-act="all">全选</button>' +
          '<button class="btn ghost sm" type="button" data-act="none">全不选</button>' +
          '<button class="btn ghost sm" type="button" data-act="reset">恢复默认</button>' +
        '</div>' +
        '<div id="lcmsColFields" style="max-height:52vh;overflow-y:auto;border:1px solid var(--line);' +
          'border-radius:10px;padding:8px 12px"></div>' +
        '<div class="btn-row">' +
          '<button class="btn ghost" type="button" data-act="cancel">取消</button>' +
          '<button class="btn" type="button" data-act="ok">确定</button>' +
        '</div>' +
      '</div>';
    document.body.appendChild(div);
  }

  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, c => ({
      '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[c]));
  }

  let cur = null;   // { page, cols, onSaved }

  function renderList() {
    const box = document.getElementById('lcmsColFields');
    const cbStyle = 'width:15px;height:15px;min-width:15px;flex:0 0 auto;margin:0;padding:0;';
    const txtStyle = 'flex:1;min-width:0;width:auto;padding:5px 8px;border:1px solid var(--line,#e3e6f0);' +
      'border-radius:8px;font-size:12.5px;font-weight:400;margin:0';
    const mvBtn = (dir, dis, txt, title) =>
      '<button type="button" class="col-mv" data-mv="' + dir + '"' + (dis ? ' disabled' : '') +
        ' title="' + title + '">' + txt + '</button>';
    box.innerHTML = cur.cols.map((c, i) =>
      '<div class="col-row" data-key="' + esc(c.key) + '" data-idx="' + i + '">' +
        '<span class="col-grip" draggable="true" title="按住拖动调整顺序">⠿</span>' +
        '<input type="checkbox" data-key="' + esc(c.key) + '"' + (c.show ? ' checked' : '') +
          ' style="' + cbStyle + '" onchange="LcmsCols._refreshSub()">' +
        '<input type="text" data-label="' + esc(c.key) + '" value="' + esc(c.label) + '" title="页面显示名称（可修改）"' +
          ' style="' + txtStyle + '">' +
        '<span style="flex:0 0 auto;color:#9aa0b4;font-size:11px;max-width:130px;overflow:hidden;' +
          'text-overflow:ellipsis;white-space:nowrap">' + esc(c.column || c.key) + '</span>' +
        mvBtn('up', i === 0, '↑', '上移') +
        mvBtn('down', i === cur.cols.length - 1, '↓', '下移') +
      '</div>'
    ).join('');
    bindList();
    refreshSub();
  }

  /** 把弹窗里的勾选 / 列名回写到 cur.cols（拖动、保存前都必须先同步，否则会丢编辑） */
  function syncFromDom() {
    if (!cur) return;
    const box = document.getElementById('lcmsColFields');
    if (!box) return;
    cur.cols.forEach(c => {
      const cb = box.querySelector('input[data-key="' + c.key + '"]');
      const li = box.querySelector('input[data-label="' + c.key + '"]');
      if (cb) c.show = !!cb.checked;
      if (li) c.label = li.value;
    });
  }

  /** 绑定上移 / 下移按钮与拖拽手柄 */
  function bindList() {
    const box = document.getElementById('lcmsColFields');
    if (!box) return;
    box.querySelectorAll('.col-mv').forEach(btn => {
      btn.onclick = () => {
        syncFromDom();
        const rows = Array.prototype.slice.call(box.querySelectorAll('.col-row'));
        const i = rows.indexOf(btn.closest('.col-row'));
        const j = btn.dataset.mv === 'up' ? i - 1 : i + 1;
        if (i < 0 || j < 0 || j >= cur.cols.length) return;
        const moved = cur.cols.splice(i, 1)[0];
        cur.cols.splice(j, 0, moved);
        renderList();
      };
    });

    let dragRow = null;      // 正在拖动的行
    let dropTarget = null;   // { key, after }：落到哪一行的前 / 后
    const clearMarks = () => {
      box.querySelectorAll('.col-row').forEach(r => { r.style.boxShadow = ''; });
    };
    // 拖动期间不移动 DOM（移动被拖节点会中断 HTML5 拖拽），只在松手时按目标位置重排数组
    const commitDrop = () => {
      if (!dragRow || !dropTarget) return;
      syncFromDom();
      const from = cur.cols.findIndex(c => c.key === dragRow.getAttribute('data-key'));
      if (from < 0) return;
      const arr = cur.cols.slice();
      const moved = arr.splice(from, 1)[0];
      let idx = arr.findIndex(c => c.key === dropTarget.key);
      if (idx < 0) return;
      if (dropTarget.after) idx += 1;
      arr.splice(idx, 0, moved);
      cur.cols = arr;
    };

    box.querySelectorAll('.col-grip').forEach(g => {
      g.addEventListener('dragstart', e => {
        dragRow = g.closest('.col-row');
        if (!dragRow) return;
        dragRow.classList.add('dragging');
        e.dataTransfer.effectAllowed = 'move';
        try { e.dataTransfer.setData('text/plain', dragRow.getAttribute('data-key') || ''); } catch (err) { /* 老浏览器忽略 */ }
      });
      g.addEventListener('dragend', () => {
        commitDrop();
        dragRow = null;
        dropTarget = null;
        renderList();   // 统一重绘：清高亮、恢复按钮禁用态、按新顺序显示
      });
    });

    // 用属性方式赋值：renderList 会重复调用，避免 addEventListener 叠加
    box.ondragover = e => {
      if (!dragRow) return;
      e.preventDefault();
      // 拖到列表上下边缘时自动滚动（字段多时需要）
      const rb = box.getBoundingClientRect();
      if (e.clientY < rb.top + 26) box.scrollTop -= 10;
      else if (e.clientY > rb.bottom - 26) box.scrollTop += 10;
      const el = e.target && e.target.closest ? e.target.closest('.col-row') : null;
      clearMarks();
      if (!el || el === dragRow) { dropTarget = null; return; }
      const b = el.getBoundingClientRect();
      const mid = b.top + b.height / 2;
      const insertAfter = e.clientY > mid;
      dropTarget = { key: el.getAttribute('data-key'), after: insertAfter };
      el.style.boxShadow = insertAfter ? 'inset 0 -2px 0 #6d5df6' : 'inset 0 2px 0 #6d5df6';
    };
    box.ondrop = e => { if (dragRow) e.preventDefault(); };
  }

  function refreshSub() {
    const n = document.querySelectorAll('#lcmsColFields input[type=checkbox]:checked').length;
    const el = document.getElementById('lcmsColSub');
    if (el) {
      el.textContent = '共 ' + cur.cols.length + ' 个字段（= 数据库列），已选 ' + n + ' 个' +
        (n === 0 ? '（至少选 1 个）' : '');
    }
  }

  function openModal(page, cols, onSaved) {
    ensureModal();
    cur = { page, cols: cols.map(c => Object.assign({}, c)), onSaved };
    renderList();
    const m = document.getElementById('lcmsColModal');
    m.classList.add('show');
    m.querySelectorAll('[data-act]').forEach(b => {
      b.onclick = () => {
        const act = b.dataset.act;
        if (act === 'all' || act === 'none' || act === 'reset') {
          if (act === 'reset') {
            // 恢复默认 = 全部显示 + 名称回到数据库标签（列顺序保持当前排列不动）
            cur.cols.forEach(c => { c.label = c.labelDb || c.label; c.show = true; });
          } else {
            const on = act !== 'none';
            m.querySelectorAll('#lcmsColFields input[type=checkbox]').forEach(cb => { cb.checked = on; });
            syncFromDom();
          }
          renderList();
          refreshSub();
        } else if (act === 'cancel') {
          m.classList.remove('show');
        } else if (act === 'ok') {
          doSave();
        }
      };
    });
  }

  function doSave() {
    syncFromDom();   // 勾选 / 列名以弹窗里的最新状态为准
    const items = cur.cols.map((c, i) => ({
      column: c.column || c.key,
      show: c.show ? 1 : 0,
      label: String(c.label || '').trim() || c.labelDb || c.label || c.key,
      sort: i            // 弹窗里的排列顺序即保存顺序
    }));
    if (!items.some(i => i.show)) {
      alert('请至少选择一个字段');
      return;
    }
    api('/api/lcms/column-config/save', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ page: cur.page, items })
    }).then(r => {
      if (!r || r.ok === false) throw new Error((r && r.msg) || '保存失败');
      document.getElementById('lcmsColModal').classList.remove('show');
      return load(cur.page).then(() => { if (cur.onSaved) cur.onSaved(); });
    }).catch(e => alert(e.message || '保存失败'));
  }

  global.LcmsCols = {
    load: load,
    merged: merged,
    openModal: openModal,
    refreshSub: refreshSub,
    _refreshSub: refreshSub
  };
})(window);
