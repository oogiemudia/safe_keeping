/* Safe Keeping phone app: hides Claude's own top bar (title, account, comments, Claude, Share, full screen) while the
   app page is open in the app, so the app page fills the screen. Runs in claude.ai's page, not in the app page.
   It doesn't rely on claude.ai's class names: it finds the app page's frame (the biggest one on the page) and hides
   whatever sits above it or lies across its top edge. If a gap is still left, the frame is pinned to the full screen,
   except while Claude shows a dialog (a permission question, say), so those are never covered.
   claude.ai's security policy blocks added <style> blocks (that's why 1.2.2 did nothing), so every change is made
   directly on the element's own style, which the policy allows, and the original values are put back on undo.
   Safe to run again and again; window.__skbar.off() puts everything back. Only acts on artifact pages. */
(function () {
  var W = window;
  if (W.__skbar) { W.__skbar.on(); return; }
  var HIDE = "data-sk-hide", PIN = "data-sk-pin", on = true;
  var saved = new Map();      // element -> {property: [old value, old priority]}
  var PIN_KEYS = ["position", "top", "left", "right", "bottom", "width", "height", "max-width", "max-height",
                  "margin", "border", "border-radius", "transform", "z-index"];

  function setImp(el, props) {
    var s = saved.get(el); if (!s) { s = {}; saved.set(el, s); }
    for (var k in props) {
      if (!(k in s)) s[k] = [el.style.getPropertyValue(k), el.style.getPropertyPriority(k)];
      el.style.setProperty(k, props[k], "important");
    }
  }
  function restore(el, keys) {
    var s = saved.get(el); if (!s) return;
    var ks = keys || Object.keys(s);
    for (var i = 0; i < ks.length; i++) {
      var k = ks[i]; if (!(k in s)) continue;
      if (s[k][0]) el.style.setProperty(k, s[k][0], s[k][1]); else el.style.removeProperty(k);
      delete s[k];
    }
    if (!Object.keys(s).length) saved.delete(el);
  }
  function hide(el) { el.setAttribute(HIDE, ""); setImp(el, {display: "none"}); }
  function pin(f, top, left) {
    f.setAttribute(PIN, "");
    setImp(f, {position: "fixed", top: top + "px", left: left + "px", right: "auto", bottom: "auto", width: "100vw", height: "100vh",
      "max-width": "none", "max-height": "none", margin: "0", border: "0", "border-radius": "0", transform: "none", "z-index": "2147483000"});
  }
  function unpin(f) { f.removeAttribute(PIN); restore(f, PIN_KEYS); }

  function artifactPage() { return /\/artifact/.test(location.pathname); }
  function visible(el) { var r = el.getBoundingClientRect(); return r.width > 0 && r.height > 0; }
  function careLog() {
    var fs = document.querySelectorAll("iframe"), best = null, area = 0;
    for (var i = 0; i < fs.length; i++) {
      var f = fs[i];
      if (f.hasAttribute(PIN)) return f;
      var r = f.getBoundingClientRect(), a = r.width * r.height;
      if (r.width >= 200 && r.height >= 200 && a > area) { area = a; best = f; }
    }
    return best;
  }
  function clear() {
    saved.forEach(function (s, el) { el.removeAttribute(HIDE); el.removeAttribute(PIN); restore(el); });
    saved.clear();
    var left = document.querySelectorAll("[" + HIDE + "],[" + PIN + "]");
    for (var i = 0; i < left.length; i++) { left[i].removeAttribute(HIDE); left[i].removeAttribute(PIN); }
  }
  var DIALOG = "[role=dialog],[role=alertdialog],[aria-modal=true],dialog[open]";
  function dialogOpen() {
    var d = document.querySelectorAll(DIALOG);
    for (var i = 0; i < d.length; i++) if (visible(d[i])) return true;
    return false;
  }
  var lastTop = 0, lastLeft = 0, lastNote = "";
  /* one line in the app's Background log whenever the outcome changes, so a failure can be explained */
  function note(t) {
    if (t === lastNote) return; lastNote = t;
    try { if (W.HomeApp && typeof W.HomeApp.barReport === "function") W.HomeApp.barReport(t); } catch (e) {}
  }
  function tick() {
    if (!on || !artifactPage()) { if (saved.size) clear(); return; }
    var f = careLog();
    if (!f) { note("waiting for the app page (" + document.querySelectorAll("iframe").length + " frames on the page)"); return; }
    if (f.hasAttribute(PIN)) unpin(f);                          // measure where the page itself puts it
    var fr = f.getBoundingClientRect(), vh = window.innerHeight;
    // everything beside the frame's ancestors that sits above it, or lies across its top edge like a bar
    for (var node = f; node && node !== document.body && node.parentElement; node = node.parentElement) {
      var kids = node.parentElement.children;
      for (var i = 0; i < kids.length; i++) {
        var s = kids[i];
        if (s === node || s.hasAttribute(HIDE) || /^(SCRIPT|STYLE|LINK|META|TEMPLATE)$/.test(s.tagName) || !visible(s)) continue;
        if (s.matches("[role=dialog],[role=alertdialog],[aria-modal=true],dialog") || s.querySelector(DIALOG)) continue;
        var r = s.getBoundingClientRect();
        var above = r.bottom <= fr.top + 1 && r.height < vh * 0.4;
        var acrossTop = r.top <= fr.top + 2 && r.bottom <= fr.top + 90 && r.height <= 90 && r.width >= fr.width * 0.6;
        if (above || acrossTop) hide(s);
      }
    }
    fr = f.getBoundingClientRect();
    if (fr.top > 2 && !dialogOpen()) {
      pin(f, lastTop, lastLeft);
      // a transformed wrapper makes "fixed" start from the wrapper, not the screen: shift back by the difference
      var p = f.getBoundingClientRect();
      if (Math.abs(p.top) > 0.5 || Math.abs(p.left) > 0.5) { lastTop -= p.top; lastLeft -= p.left; pin(f, lastTop, lastLeft); }
    }
    var g = f.getBoundingClientRect(), n = document.querySelectorAll("[" + HIDE + "]").length;
    note((n ? "hidden (" + n + " part" + (n > 1 ? "s" : "") + ")" : "nothing found above the app page") + ", app page at " + Math.round(g.top) + " px, " +
      Math.round(g.width) + "×" + Math.round(g.height) + " of " + window.innerWidth + "×" + vh + (f.hasAttribute(PIN) ? ", pinned" : "") + (dialogOpen() ? ", Claude dialog open" : ""));
  }
  W.__skbar = {
    on: function () { on = true; tick(); },
    off: function () { on = false; clear(); }
  };
  tick();
  setInterval(tick, 700);
})();
