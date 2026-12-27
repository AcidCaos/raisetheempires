// Counts WebGL work per animation frame in the game page (paste into eval-webview.mjs or the DevTools console).
// High bindFramebuffer / blitFramebuffer / renderbufferStorageMultisample / createTexture counts per frame mean
// Ruffle is rendering objects off-screen every frame (filters, blend modes, cacheAsBitmap on animated content).
// Usage: node eval-webview.mjs "$(cat gl-count.js)"   -> prints per-frame averages over 5 s
(async () => {
  const P = WebGL2RenderingContext.prototype, c = {}, orig = {};
  for (const k of ["useProgram", "bindFramebuffer", "blitFramebuffer", "renderbufferStorageMultisample", "createTexture", "bufferSubData", "texSubImage2D"]) {
    c[k] = 0; orig[k] = P[k];
    P[k] = function () { c[k]++; return orig[k].apply(this, arguments); };
  }
  let frames = 0, run = true;
  (function tick() { frames++; if (run) requestAnimationFrame(tick); })();
  await new Promise((r) => setTimeout(r, 5000));
  run = false;
  for (const k in orig) P[k] = orig[k];
  const out = { fps: frames / 5 };
  for (const k in c) out[k + "/frame"] = +(c[k] / Math.max(frames, 1)).toFixed(1);
  return JSON.stringify(out);
})()
