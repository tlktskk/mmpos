/* mmPOS native bridge — injected by the Android, iOS and desktop apps into https://tlktskk.github.io/mmpos/
   The web app stays unchanged: this file makes the native app look like
   - the "mmPOS Print Helper" on localhost:9123 (direct printing to a network receipt printer, no PC needed)
   - a browser that can window.print(), download files, open popups and speak Thai. */
(() => {
  if (window.__mmBridge) return;
  window.__mmBridge = true;

  /* ---- transport to the native side: call(cmd, args) -> Promise ---- */
  let call;
  if (window.MMAndroid) { // Android: @JavascriptInterface, answer comes back through __mmCb
    const wait = {}; let seq = 0;
    window.__mmCb = (id, ok, val) => { const w = wait[id]; if (!w) return; delete wait[id]; ok ? w[0](val) : w[1](new Error(val)); };
    call = (cmd, args) => new Promise((res, rej) => { const id = ++seq; wait[id] = [res, rej]; window.MMAndroid.call(id, cmd, JSON.stringify(args || {})); });
  } else if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.mm) { // iOS: WKScriptMessageHandlerWithReply
    call = (cmd, args) => window.webkit.messageHandlers.mm.postMessage({ cmd, args: args || {} });
  } else if (window.__TAURI_INTERNALS__) { // desktop (Tauri)
    call = (cmd, args) => window.__TAURI_INTERNALS__.invoke('mm_' + cmd.replace(/[A-Z]/g, c => '_' + c.toLowerCase()), args || {});
  } else return;
  const platform = window.MMAndroid ? 'android' : window.__TAURI_INTERNALS__ ? 'desktop' : 'ios';
  window.mmNative = { platform, call };

  /* ---- direct printing: answer the web app's calls to the print helper ---- */
  const HELPER = 'http://localhost:9123';
  const json = (o, status = 200) => new Response(JSON.stringify(o), { status, headers: { 'Content-Type': 'application/json' } });
  const realFetch = window.fetch.bind(window);
  window.fetch = async (input, init) => {
    const url = typeof input === 'string' ? input : input && input.url;
    if (url && url.startsWith(HELPER + '/')) {
      const path = url.slice(HELPER.length).split('?')[0];
      if (path === '/ping') return json({ ok: true, app: 'mmPOS-native', platform });
      if (path === '/print') {
        try {
          const b = JSON.parse(init && init.body || '{}');
          await call('print', { ip: String(b.ip || ''), port: +b.port || 9100, data: String(b.data || '') });
          return json({ ok: true });
        } catch (e) { return json({ ok: false, error: String(e && e.message || e) }, 500); }
      }
      return json({ ok: false, error: 'not found' }, 404);
    }
    return realFetch(input, init);
  };

  /* ---- page printing (receipt via the system print dialog, QR sheets) ---- */
  const snapshot = doc => {
    const root = doc.documentElement.cloneNode(true);
    root.querySelectorAll('script').forEach(s => s.remove());
    return '<!DOCTYPE html>' + root.outerHTML;
  };
  const printDoc = doc => call('printHtml', { html: snapshot(doc), base: doc.baseURI || location.href }).catch(e => alert('สั่งพิมพ์ไม่ได้: ' + e.message));
  const mac = /Mac/.test(navigator.platform);
  if (platform !== 'desktop') window.print = () => { printDoc(document); };
  else if (mac) window.print = () => { call('printPage').catch(e => alert('สั่งพิมพ์ไม่ได้: ' + e.message)); };

  /* ---- window.open('') + document.write (QR sheet): show it in a full-screen layer ---- */
  window.open = (url) => {
    if (url && url !== 'about:blank') { openOut(url); return null; }
    const box = document.createElement('div');
    box.style.cssText = 'position:fixed;inset:0;z-index:2147483647;background:#fff;display:flex;flex-direction:column';
    const bar = document.createElement('div');
    bar.style.cssText = 'display:flex;gap:8px;padding:8px;padding-top:max(8px,env(safe-area-inset-top));background:#1d1f22';
    const btn = (t, f) => { const b = document.createElement('button'); b.textContent = t; b.style.cssText = 'font:inherit;font-size:17px;padding:8px 16px;border-radius:10px;border:0'; b.onclick = f; bar.appendChild(b); return b; };
    const fr = document.createElement('iframe');
    fr.style.cssText = 'flex:1;border:0;width:100%';
    btn('✕ ปิด', () => box.remove());
    btn('🖨 พิมพ์', () => fr.contentWindow.print());
    box.append(bar, fr); document.body.appendChild(box);
    const w = fr.contentWindow;
    if (platform !== 'desktop') w.print = () => { printDoc(fr.contentDocument); };
    w.close = () => box.remove();
    return w;
  };

  /* ---- links that leave the app: maps, tel:, rider/order pages → system browser / app ---- */
  const openOut = url => call('open', { url: new URL(url, location.href).href }).catch(() => {});
  document.addEventListener('click', e => {
    const a = e.target.closest && e.target.closest('a[href]');
    if (!a || a.hasAttribute('download')) return;
    const href = a.getAttribute('href');
    if (!href || href.startsWith('#') || href.startsWith('javascript:')) return;
    const u = new URL(href, location.href);
    const inApp = u.origin === location.origin && u.pathname === location.pathname;
    if (a.target === '_blank' || !inApp) { e.preventDefault(); openOut(u.href); }
  }, true);

  /* ---- downloads (CSV, backup): blob links → save / share sheet ---- */
  const realClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (!this.hasAttribute('download') || !/^(blob|data):/.test(this.href)) return realClick.call(this);
    const name = this.getAttribute('download') || 'mmpos.txt';
    fetch(this.href).then(r => r.blob()).then(b => new Promise((res, rej) => {
      const fr = new FileReader(); fr.onload = () => res([b.type, String(fr.result).split(',')[1] || '']); fr.onerror = rej; fr.readAsDataURL(b);
    })).then(([mime, data]) => call('save', { name, mime: mime || 'application/octet-stream', data }))
      .then(where => { if (where) toastish('บันทึกไฟล์แล้ว: ' + where); })
      .catch(e => alert('บันทึกไฟล์ไม่ได้: ' + e.message));
  };
  const toastish = t => { if (typeof window.toast === 'function') window.toast(t); };

  /* ---- Thai voice for new online orders (Android WebView has no speechSynthesis) ---- */
  if (platform === 'android') {
    const voice = { name: 'Android', lang: 'th-TH', default: true, localService: true, voiceURI: 'android-th' };
    const def = (o, k, v) => { try { Object.defineProperty(o, k, { value: v, configurable: true, writable: true }); } catch (e) { try { o[k] = v; } catch (e2) {} } };
    def(window, 'SpeechSynthesisUtterance', function (text) { this.text = String(text || ''); this.rate = 1; this.lang = 'th-TH'; this.volume = 1; });
    def(window, 'speechSynthesis', { getVoices: () => [voice], speak: u => { call('speak', { text: u.text, rate: u.rate || 1 }).catch(() => {}); }, cancel: () => {}, pause: () => {}, resume: () => {}, speaking: false, pending: false, onvoiceschanged: null, addEventListener: () => {} });
  }

  /* ---- keep the kitchen screen (KDS) awake ---- */
  if (!navigator.wakeLock) {
    const lock = { request: async () => {
      await call('awake', { on: true });
      const l = { released: false, type: 'screen', addEventListener: () => {}, removeEventListener: () => {},
        release: async () => { l.released = true; await call('awake', { on: false }); } };
      return l;
    } };
    try { Object.defineProperty(navigator, 'wakeLock', { value: lock, configurable: true }); } catch (e) {}
  }
})();
