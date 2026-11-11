/* 顶部导航统一注入（类似 include）：
   文字中转 / 文件中转 恒显示；商城 / 地址库 按房间开关显示。
   各页面只需放置 <div id="zzz-nav"></div> 并引入本文件即可。 */
(function () {
  const segs = location.pathname.split('/').filter(Boolean);
  const ROOM = (segs.length >= 2 && segs[1] === 'zzz') ? decodeURIComponent(segs[0]) : null;
  const base = ROOM ? '/' + encodeURIComponent(ROOM) + '/zzz' : '/zzz';
  const api = ROOM ? '/' + encodeURIComponent(ROOM) + '/api/zzz' : '/api/zzz';

  const host = document.getElementById('zzz-nav');
  if (!host) return;

  // 当前激活页
  const path = location.pathname;
  let active = 'text';
  if (path.endsWith('/file.html')) active = 'file';
  else if (path.endsWith('/merchant.html')) active = 'mall';
  else if (path.endsWith('/address.html')) active = 'addr';
  else if (path.endsWith('/take-number.html')) active = 'take';
  else if (path.endsWith('/wc.html')) active = 'wc';
  else if (path.endsWith('/follower.html')) active = 'follower';
  else if (path.endsWith('/warehouse.html')) active = 'warehouse';
  else if (path.endsWith('/fudai.html')) active = 'fudai';

  const ALL = [
    { id: 'text', icon: '📝', label: '文字中转', href: base + '/' },
    { id: 'file', icon: '📁', label: '文件中转', href: base + '/file.html', check: 'file-enabled' },
    { id: 'mall', icon: '🛍️', label: '商城', href: base + '/merchant.html', check: 'shops' },
    { id: 'addr', icon: '🏠', label: '地址库', href: base + '/address.html', check: 'address' },
    { id: 'take', icon: '🔢', label: '取号', href: base + '/take-number.html', check: 'take-number-enabled' },
    { id: 'wc', icon: '💬', label: 'WC', href: base + '/wc.html', check: 'wc-enabled' },
    { id: 'follower', icon: '🧑‍💼', label: '跟单', href: base + '/follower.html', check: 'follower-enabled' },
    { id: 'warehouse', icon: '📦', label: '库管', href: base + '/warehouse.html', check: 'warehouse-enabled' },
    { id: 'fudai', icon: '🎁', label: '猛中福袋', href: base + '/fudai.html', check: 'fudai-enabled' }
  ];

  // 注入样式
  const style = document.createElement('style');
  style.textContent =
    '.zzz-nav{display:grid;gap:6px;background:#e9ebf8;border-radius:13px;padding:5px;margin-bottom:14px;}' +
    '.zzz-nav a{display:flex;align-items:center;justify-content:center;gap:4px;padding:11px 0;border-radius:10px;font-size:13px;font-weight:700;color:#6b7186;text-decoration:none;white-space:nowrap;background:#dfe3f3;}' +
    '.zzz-nav a.active{background:#fff;color:#20233a;box-shadow:0 4px 14px rgba(78,84,200,.14);}';
  document.head.appendChild(style);

  function enabledOf(type) {
    return fetch(api + '/' + type)
      .then(r => r.json())
      .then(d => !!d.enabled)
      .catch(() => false);
  }

  async function render() {
    const items = [ALL[0]];
    const [fileOn, mallOn, addrOn, takeOn, wcOn, followerOn, warehouseOn, fudaiOn] = await Promise.all([
      enabledOf('file-enabled'), enabledOf('shops'), enabledOf('address'), enabledOf('take-number-enabled'),
      enabledOf('wc-enabled'), enabledOf('follower-enabled'), enabledOf('warehouse-enabled'), enabledOf('fudai-enabled')
    ]);
    if (fileOn) items.push(ALL[1]);
    if (mallOn) items.push(ALL[2]);
    if (addrOn) items.push(ALL[3]);
    if (takeOn) items.push(ALL[4]);
    if (wcOn) items.push(ALL[5]);
    if (followerOn) items.push(ALL[6]);
    if (warehouseOn) items.push(ALL[7]);
    if (fudaiOn) items.push(ALL[8]);

    const nav = document.createElement('div');
    nav.className = 'zzz-nav';
    nav.style.gridTemplateColumns = 'repeat(' + items.length + ', 1fr)';
    items.forEach(it => {
      const a = document.createElement('a');
      a.href = it.href;
      a.className = it.id === active ? 'active' : '';
      a.textContent = it.icon + ' ' + it.label;
      nav.appendChild(a);
    });
    host.innerHTML = '';
    host.appendChild(nav);
  }

  render();
})();
