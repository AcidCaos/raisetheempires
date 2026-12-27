// CPU-profiles the game's WebView on the phone for N seconds and prints where time goes.
// Usage: node profile-webview.mjs [seconds=15]
// Needs a debug build (WebView debugging on) and the game page open on the phone.
import { execFileSync } from "node:child_process";
import { writeFileSync } from "node:fs";

const secs = Number(process.argv[2] || 15);
const adb = process.env.LOCALAPPDATA + "\\Android\\Sdk\\platform-tools\\adb.exe";
const sockets = execFileSync(adb, ["shell", "cat", "/proc/net/unix"]).toString()
  .split("\n").map((l) => l.trim().split(/\s+/).pop()).filter((s) => s && s.startsWith("@webview_devtools_remote_"));
if (!sockets.length) throw new Error("no WebView devtools socket: is the app open?");
execFileSync(adb, ["forward", "tcp:9333", "localabstract:" + sockets[0].slice(1)]);

const targets = await (await fetch("http://127.0.0.1:9333/json/list")).json();
const page = targets.find((t) => t.type === "page" && /mobile/.test(t.url)) || targets.find((t) => t.type === "page");
console.log("target:", page.url);

const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0;
const pending = new Map();
ws.onmessage = (m) => { const d = JSON.parse(m.data); if (pending.has(d.id)) { pending.get(d.id)(d); pending.delete(d.id); } };
const call = (method, params = {}) => new Promise((res) => { pending.set(++id, res); ws.send(JSON.stringify({ id, method, params })); });
await new Promise((r) => (ws.onopen = r));

await call("Profiler.enable");
await call("Profiler.setSamplingInterval", { interval: 1000 });
await call("Profiler.start");
console.log(`profiling ${secs}s...`);
await new Promise((r) => setTimeout(r, secs * 1000));
const { result } = await call("Profiler.stop");
ws.close();
const p = result.profile;
writeFileSync("webview.cpuprofile", JSON.stringify(p));   // open in Chrome DevTools > Performance

// Self time per node = samples * avg interval.
const dt = (p.endTime - p.startTime) / 1000 / p.samples.length;   // ms per sample
const count = new Map();
for (const s of p.samples) count.set(s, (count.get(s) || 0) + 1);
const byFn = new Map(), byKind = new Map();
for (const n of p.nodes) {
  const ms = (count.get(n.id) || 0) * dt;
  if (!ms) continue;
  const f = n.callFrame;
  const name = (f.functionName || "(anon)") + " " + (f.url ? f.url.split("/").pop() : "");
  byFn.set(name, (byFn.get(name) || 0) + ms);
  const kind = /^\((idle|program|garbage collector)\)/.test(f.functionName) ? f.functionName
    : f.url.endsWith(".wasm") || /wasm/.test(f.url) || /^\$?wasm-function/.test(f.functionName) ? "ruffle wasm" : "js";
  byKind.set(kind, (byKind.get(kind) || 0) + ms);
}
const total = [...byKind.values()].reduce((a, b) => a + b, 0);
const pct = (ms) => (100 * ms / total).toFixed(1).padStart(5) + "%";
console.log("\n== by kind");
for (const [k, ms] of [...byKind].sort((a, b) => b[1] - a[1])) console.log(pct(ms), k);
console.log("\n== top functions (self time)");
for (const [k, ms] of [...byFn].sort((a, b) => b[1] - a[1]).slice(0, 25)) console.log(pct(ms), k);
