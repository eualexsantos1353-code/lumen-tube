// LUMEN TUBIO: solves the "n" of the signed-in TV links with yt-dlp's solver (yt-dlp/ejs, Unlicense).
// Runs in a Worker because the solver assigns globalThis.location, which on a page would navigate away.
// The globals below are made to look like node's, where this was proven to work.
const _post = self.postMessage.bind(self);
const _set = (k, v) => { try { Object.defineProperty(globalThis, k, { value: v, writable: true, configurable: true }); } catch (e) {} };
_set("location", new URL("https://www.youtube.com/watch?v=yt-dlp-wins"));
_set("XMLHttpRequest", undefined);
_set("fetch", undefined);
_set("WebSocket", undefined);
let _prepared = null;
self.onmessage = (ev) => {
  const m = ev.data;
  try {
    const run = jsc.default || jsc;
    if (m.prepared) _prepared = m.prepared;
    let fresh = null;
    if (m.player) {
      const out = run({ type: "player", player: m.player, output_preprocessed: true, requests: [] });
      _prepared = fresh = out.preprocessed_player;
    }
    let n = null;
    if (m.n) {
      const r = run({ type: "preprocessed", preprocessed_player: _prepared, requests: [{ type: "n", challenges: [m.n] }] }).responses[0];
      if (r.type !== "result") throw r.error;
      n = r.data[m.n];
      if (!n || n === m.n) throw "n unchanged";
    }
    _post({ id: m.id, n, prepared: fresh });
  } catch (e) {
    _post({ id: m.id, error: String((e && e.message) || e).slice(0, 160) });
  }
};
