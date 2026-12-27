(function () {
  if ('serviceWorker' in navigator) {
    navigator.serviceWorker.register('./sw.js').catch(function () {});
  }
  var ua = navigator.userAgent || '';
  var isIOS = /iPhone|iPad|iPod/i.test(ua) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
  var standalone = window.matchMedia && window.matchMedia('(display-mode: standalone)').matches || window.navigator.standalone === true;
  if (!isIOS || standalone) return;
  try { if (sessionStorage.getItem('iosBannerClosed') === '1') return; } catch (e) {}

  var bar = document.createElement('div');
  bar.dir = 'rtl';
  bar.style.cssText = 'position:fixed;left:12px;right:12px;bottom:14px;z-index:99999;background:rgba(13,26,54,.96);color:#f0dfa8;border:1px solid rgba(214,178,90,.58);border-radius:16px;padding:12px 14px;font-family:Tajawal,-apple-system,sans-serif;font-size:13px;line-height:1.65;box-shadow:0 12px 32px rgba(0,0,0,.55);display:flex;align-items:center;gap:10px;';
  bar.innerHTML =
    '<div style="flex:1"><strong style="color:#d6b25a">لتثبيت مَكنون على شاشة الآيفون:</strong><br>اضغط زر <b>المشاركة ⬆</b> أسفل Safari ثم اختر <b>«إضافة إلى الشاشة الرئيسية»</b>.</div>' +
    '<button type="button" aria-label="إغلاق" style="background:rgba(255,255,255,.12);color:#fff;border:0;border-radius:10px;width:30px;height:30px;font-size:16px;cursor:pointer;flex-shrink:0">✕</button>';
  bar.querySelector('button').onclick = function () {
    bar.remove();
    try { sessionStorage.setItem('iosBannerClosed', '1'); } catch (e) {}
  };
  document.addEventListener('DOMContentLoaded', function () { document.body.appendChild(bar); });
  if (document.body) document.body.appendChild(bar);
})();
