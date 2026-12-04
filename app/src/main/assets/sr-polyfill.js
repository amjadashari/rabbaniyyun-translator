// Replaces the browser's SpeechRecognition with the app's native one (no beep).
(function () {
  if (!window.AndroidSpeech || window.__rtSR) return;
  window.__rtSR = true;
  var cur = null;
  function item(t, fin) { var x = [{ transcript: t, confidence: 1 }]; x.isFinal = fin; x.item = function (i) { return this[i]; }; return x; }
  function list(a) { a.item = function (i) { return this[i]; }; return a; }
  function fire(r, name, ev) { ev = ev || {}; ev.type = name; ev.target = r; try { r['on' + name] && r['on' + name](ev); } catch (e) { console.error(e); } }
  function SR() { this.lang = ''; this.continuous = false; this.interimResults = false; this.maxAlternatives = 1; this._finals = []; }
  SR.prototype.start = function () {
    if (cur && cur !== this) { AndroidSpeech.abort(); }
    cur = this; this._finals = [];
    AndroidSpeech.start(this.lang || navigator.language || 'en-US', !!this.continuous, !!this.interimResults);
  };
  SR.prototype.stop = function () { if (cur === this) AndroidSpeech.stop(); };
  SR.prototype.abort = function () { if (cur === this) { cur = null; AndroidSpeech.abort(); } };
  SR.prototype.addEventListener = function (n, f) { this['on' + n] = f; };
  window.__rtEvent = function (type, text) {
    var r = cur; if (!r) return;
    if (type === 'partial' || type === 'final') {
      var fin = type === 'final';
      if (!fin && !r.interimResults) return;
      var res = r._finals.slice(); res.push(item(text, fin));
      var idx = r._finals.length;
      if (fin) r._finals.push(item(text, true));
      fire(r, 'result', { resultIndex: idx, results: list(res) });
    } else if (type === 'error') {
      fire(r, 'error', { error: text });
    } else if (type === 'end') {
      cur = null; fire(r, 'end');
    } else fire(r, type);
  };
  window.SpeechRecognition = window.webkitSpeechRecognition = SR;
})();
