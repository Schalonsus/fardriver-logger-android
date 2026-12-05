/* Wird von der Android-App in Viewer und Overlay eingeblendet. */
(function () {
  if (window.__fdShim || !window.FDApp) return;
  window.__fdShim = true;
  var A = window.FDApp;

  function b64(u8) {
    var s = "", CH = 0x8000;
    for (var i = 0; i < u8.length; i += CH) s += String.fromCharCode.apply(null, u8.subarray(i, Math.min(u8.length, i + CH)));
    return btoa(s);
  }
  function toU8(d) {
    if (d instanceof Uint8Array) return Promise.resolve(d);
    if (d instanceof ArrayBuffer) return Promise.resolve(new Uint8Array(d));
    if (ArrayBuffer.isView(d)) return Promise.resolve(new Uint8Array(d.buffer, d.byteOffset, d.byteLength));
    return new Blob([d]).arrayBuffer().then(function (b) { return new Uint8Array(b); });
  }

  /* Ersatz fuer showSaveFilePicker: schreibt direkt nach Filme/Fardriver (Video) bzw. Download/Fardriver */
  window.showSaveFilePicker = async function (o) {
    var name = (o && o.suggestedName) || "export.mp4";
    var mime = /\.mp4$/i.test(name) ? "video/mp4" : /\.json$/i.test(name) ? "application/json" : "application/octet-stream";
    return {
      name: name, kind: "file",
      createWritable: async function () {
        var id = A.fileOpen(name, mime);
        if (id < 0) { var e = new Error("Datei konnte nicht angelegt werden"); e.name = "NotAllowedError"; throw e; }
        var pos = 0, closed = false;
        return {
          write: async function (a) {
            var data = a, p = null;
            if (a && typeof a === "object" && "type" in a && !(a instanceof Blob) && !ArrayBuffer.isView(a)) {
              if (a.type === "seek") { pos = a.position; return; }
              if (a.type === "truncate") return;
              data = a.data; if (a.position !== undefined && a.position !== null) p = a.position;
            }
            if (p !== null) pos = p;
            var u = await toU8(data), CH = 1 << 20;
            for (var i = 0; i < u.length; i += CH) {
              var part = u.subarray(i, Math.min(u.length, i + CH));
              if (!A.fileWrite(id, pos, b64(part))) throw new Error("Schreibfehler");
              pos += part.length;
            }
          },
          seek: async function (p) { pos = p; },
          truncate: async function () {},
          close: async function () { if (!closed) { closed = true; A.fileClose(id); } },
          abort: async function () { if (!closed) { closed = true; A.fileAbort(id); } }
        };
      }
    };
  };

  /* Downloads per <a download href="blob:..."> (z. B. Layout speichern) */
  var origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (this.download && /^(blob:|data:)/.test(this.href)) {
      var name = this.download;
      fetch(this.href).then(function (r) { return r.blob(); }).then(function (bl) {
        return bl.arrayBuffer().then(function (ab) { A.saveBlob(name, bl.type || "application/octet-stream", b64(new Uint8Array(ab))); });
      });
      return;
    }
    return origClick.apply(this, arguments);
  };

  /* Zurueck-zur-App-Knopf */
  var b = document.createElement("button");
  b.textContent = "‹ App";
  b.setAttribute("style", "position:fixed;left:10px;bottom:10px;z-index:99999;padding:9px 14px;border-radius:20px;border:1px solid #556;background:#2a313d;color:#fff;font:600 14px system-ui;box-shadow:0 2px 8px rgba(0,0,0,.4);opacity:.9");
  b.onclick = function () { A.home(); };
  document.body.appendChild(b);

  /* Log aus der App automatisch oeffnen (?log=Dateiname) */
  var m = location.search.match(/[?&]log=([^&]+)/);
  if (m) {
    var name = decodeURIComponent(m[1]);
    fetch("/logs/" + encodeURIComponent(name)).then(function (r) {
      if (!r.ok) throw new Error(r.status);
      return r.text();
    }).then(function (t) {
      var f = new File([t], name, { type: "text/csv" });
      if (typeof addFiles === "function") addFiles([f]);
      else if (typeof loadLog === "function") loadLog(f);
    }).catch(function (e) { console.error("Log laden", e); });
    history.replaceState(null, "", location.pathname);
  }
})();
