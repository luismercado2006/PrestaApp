/* =====================================================================
   PrestaApp · Decoración navideña (solo visual, no toca la lógica)
   Ubicación: src/main/resources/static/js/navidad.js

   - Nieve que cae: BLANCA en modo oscuro, VERDE y ROJA en modo claro.
     Cambia sola cuando se activa/desactiva body.dark-mode.
   - Guirnalda de luces bajo la barra superior.
   - Gorro de Papá Noel en el título "PrestaApp" y en el emoji 👋.
   - Fondo con copos grandes y suaves.
   - NUEVO: carga /css/navidad-regalo.css (menú, barra inferior, botón regalo)
     y convierte la página "Mi préstamo" en "Consulta tu regalo".
   ===================================================================== */
(function () {
  'use strict';
  if (window.__xmasLoaded) return;
  window.__xmasLoaded = true;

  var doc = document;

  /* ── 0. Hoja de estilos extra (regalo, lazo, menú) ─────────── */
  (function () {
    var l = doc.createElement('link');
    l.rel = 'stylesheet';
    l.href = '/css/navidad-regalo.css';
    (doc.head || doc.documentElement).appendChild(l);
  })();

  function ready(fn) {
    if (doc.body) fn();
    else doc.addEventListener('DOMContentLoaded', fn);
  }

  ready(function () {
    var body = doc.body;

    /* ── 1. Fondo de copos grandes ─────────────────────────────── */
    var bg = doc.createElement('div');
    bg.id = 'xmas-bg';
    bg.setAttribute('aria-hidden', 'true');
    body.insertBefore(bg, body.firstChild);

    /* ── 2. Guirnalda bajo la barra superior ───────────────────── */
    var bar = doc.querySelector('.topnav, .topbar, .header');
    if (bar && !bar.querySelector('.xmas-garland')) {
      var g = doc.createElement('div');
      g.className = 'xmas-garland';
      g.setAttribute('aria-hidden', 'true');
      bar.appendChild(g);
    }

    /* ── 3. Gorro en el título cuando dice "PrestaApp" ─────────── */
    var title = doc.getElementById('page-title');
    if (title) {
      var syncHat = function () {
        title.classList.toggle('xmas-hat', title.textContent.trim() === 'PrestaApp');
      };
      syncHat();
      new MutationObserver(syncHat).observe(title, { childList: true, characterData: true, subtree: true });
    }

    /* ── 4. Gorro en el emoji 👋 del saludo ────────────────────── */
    var h2 = doc.querySelector('#page-inicio .greeting h2');
    if (h2) {
      for (var i = 0; i < h2.childNodes.length; i++) {
        var n = h2.childNodes[i];
        if (n.nodeType === 3 && n.nodeValue.indexOf('👋') !== -1) {
          var parts = n.nodeValue.split('👋');
          var wave = doc.createElement('span');
          wave.className = 'xmas-wave';
          wave.textContent = '👋';
          var frag = doc.createDocumentFragment();
          frag.appendChild(doc.createTextNode(parts[0]));
          frag.appendChild(wave);
          frag.appendChild(doc.createTextNode(parts.slice(1).join('👋')));
          h2.replaceChild(frag, n);
          break;
        }
      }
    }

    /* ── 4b. "Mi préstamo" → "Consulta tu regalo" (solo esa página) ── */
    var phoneCard = doc.getElementById('phoneCard');
    if (phoneCard) {
      body.classList.add('xmas-regalo');

      var font = doc.createElement('link');
      font.rel = 'stylesheet';
      font.href = 'https://fonts.googleapis.com/css2?family=Lobster+Two:ital,wght@1,700&display=swap';
      doc.head.appendChild(font);

      // Celular morado con cuadrícula de apps
      var ic = phoneCard.querySelector('.phone-icon');
      if (ic) {
        var colors = ['#ef4444', '#f59e0b', '#facc15', '#22c55e', '#3b82f6', '#a855f7', '#ec4899', '#14b8a6', '#f97316', '#60a5fa', '#84cc16', '#f43f5e'];
        var cells = '';
        for (var r = 0; r < 4; r++) {
          for (var c = 0; c < 3; c++) {
            cells += '<rect x="' + (11 + c * 9.6) + '" y="' + (11 + r * 11.4) + '" width="8" height="9" rx="2" fill="' + colors[r * 3 + c] + '"/>';
          }
        }
        ic.innerHTML =
          '<svg viewBox="0 0 48 66" aria-hidden="true">' +
          '<rect x="4" y="2" width="40" height="62" rx="7" fill="#7b4bb5"/>' +
          '<rect x="8" y="7" width="32" height="52" rx="4" fill="#2a1a45"/>' +
          '<rect x="19" y="3.6" width="10" height="2" rx="1" fill="#5a3592"/>' +
          cells + '</svg>';
      }

      var ttl = phoneCard.querySelector('.phone-title');
      if (ttl) ttl.textContent = 'Consulta tu regalo';

      var dsc = phoneCard.querySelector('.phone-desc');
      if (dsc) {
        dsc.textContent = 'Ingresa el número de celular para que veas el avance de tu regalo';
        if (!phoneCard.querySelector('.xmas-feliz')) {
          var fel = doc.createElement('div');
          fel.className = 'xmas-feliz';
          fel.innerHTML = '<span>Feliz Navidad</span>';
          dsc.parentNode.insertBefore(fel, dsc.nextSibling);
        }
      }

      // Teléfono rosado en el campo
      var pre = phoneCard.querySelector('.input-prefix');
      if (pre) {
        pre.innerHTML =
          '<svg width="18" height="18" viewBox="0 0 24 24" fill="#d81b60" aria-hidden="true">' +
          '<path d="M6.6 10.8c1.4 2.8 3.8 5.1 6.6 6.6l2.2-2.2c.3-.3.7-.4 1-.2 1.1.4 2.3.6 3.6.6.6 0 1 .4 1 1V20c0 .6-.4 1-1 1C10.6 21 3 13.4 3 4c0-.6.4-1 1-1h3.5c.6 0 1 .4 1 1 0 1.3.2 2.5.6 3.6.1.3 0 .7-.2 1z"/></svg>';
      }

      // Texto del botón (se conserva el icono 🔍)
      var btn = doc.getElementById('btnBuscar');
      if (btn) {
        for (var k = 0; k < btn.childNodes.length; k++) {
          var tn = btn.childNodes[k];
          if (tn.nodeType === 3 && tn.nodeValue.trim()) { tn.nodeValue = ' Ver mi regalo '; break; }
        }
      }
    }

    /* ── 5. Nieve ──────────────────────────────────────────────── */
    var reduce = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (reduce) return;

    var canvas = doc.createElement('canvas');
    canvas.id = 'xmas-snow';
    canvas.setAttribute('aria-hidden', 'true');
    body.appendChild(canvas);
    var ctx = canvas.getContext('2d');
    if (!ctx) return;

    var W = 0, H = 0, dpr = 1, dark = body.classList.contains('dark-mode');
    var flakes = [];
    var LIGHT_COLORS = ['#16a34a', '#22c55e', '#dc2626', '#ef4444', '#15803d', '#e11d48'];

    function resize() {
      dpr = Math.min(window.devicePixelRatio || 1, 2);
      W = window.innerWidth;
      H = window.innerHeight;
      canvas.width = Math.round(W * dpr);
      canvas.height = Math.round(H * dpr);
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    }

    function make(initial) {
      var big = Math.random() < 0.28;                 // 28 % son copos con forma de cristal
      return {
        x: Math.random() * W,
        y: initial ? Math.random() * H : -12,
        r: big ? 3.2 + Math.random() * 3.2 : 1.1 + Math.random() * 2.2,
        vy: 0.35 + Math.random() * 0.95,
        sway: 0.4 + Math.random() * 0.9,
        ph: Math.random() * Math.PI * 2,
        a: 0.55 + Math.random() * 0.4,
        c: Math.floor(Math.random() * LIGHT_COLORS.length),
        big: big,
        rot: Math.random() * Math.PI,
        vr: (Math.random() - 0.5) * 0.02
      };
    }

    function seed() {
      var count = Math.round(Math.min(90, Math.max(38, (W * H) / 14000)));
      flakes = [];
      for (var i = 0; i < count; i++) flakes.push(make(true));
    }

    function drawCrystal(f) {
      var r = f.r;
      ctx.save();
      ctx.translate(f.x, f.y);
      ctx.rotate(f.rot);
      ctx.beginPath();
      for (var k = 0; k < 3; k++) {
        var a = (Math.PI / 3) * k;
        ctx.moveTo(-Math.cos(a) * r, -Math.sin(a) * r);
        ctx.lineTo(Math.cos(a) * r, Math.sin(a) * r);
      }
      ctx.lineWidth = Math.max(1, r * 0.3);
      ctx.lineCap = 'round';
      ctx.stroke();
      ctx.restore();
    }

    var last = 0, running = true;
    function frame(t) {
      if (!running) return;
      var dt = Math.min(40, t - last) / 16.67 || 1;
      last = t;
      ctx.clearRect(0, 0, W, H);
      for (var i = 0; i < flakes.length; i++) {
        var f = flakes[i];
        f.y += f.vy * dt;
        f.x += Math.sin(f.ph + f.y * 0.012) * f.sway * 0.5 * dt;
        f.rot += f.vr * dt;
        if (f.y > H + 12 || f.x < -20 || f.x > W + 20) {
          flakes[i] = f = make(false);
          f.x = Math.random() * W;
        }
        var col = dark ? '#ffffff' : LIGHT_COLORS[f.c];
        ctx.globalAlpha = dark ? f.a * 0.9 : f.a;
        ctx.fillStyle = col;
        ctx.strokeStyle = col;
        if (f.big) {
          drawCrystal(f);
        } else {
          ctx.beginPath();
          ctx.arc(f.x, f.y, f.r, 0, Math.PI * 2);
          ctx.fill();
        }
      }
      ctx.globalAlpha = 1;
      requestAnimationFrame(frame);
    }

    resize();
    seed();
    window.addEventListener('resize', function () { resize(); seed(); });

    // Cambia el color de la nieve cuando se activa/desactiva el modo oscuro.
    new MutationObserver(function () {
      dark = body.classList.contains('dark-mode');
    }).observe(body, { attributes: true, attributeFilter: ['class'] });

    // Pausa la animación si la pestaña no está visible (ahorra batería).
    doc.addEventListener('visibilitychange', function () {
      if (doc.hidden) { running = false; }
      else if (!running) { running = true; last = performance.now(); requestAnimationFrame(frame); }
    });

    requestAnimationFrame(frame);
  });
})();