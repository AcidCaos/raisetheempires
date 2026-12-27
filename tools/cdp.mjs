// Drives the game in a local headless Edge/Chrome (started with --remote-debugging-port=9444)
// as if on a phone: 740x360 landscape, touch input, 2x pixels.
//
//   node cdp.mjs serve                      keep one CDP connection open (phone emulation stays on;
//                                           CDP drops emulation when a client disconnects)
//   node cdp.mjs <commands...>              send commands to the running "serve"
//
// Commands (chain with "--"):
//   open <url> | shot <file.png> | tap <x> <y> [holdMs] | drag <x1> <y1> <x2> <y2>
//   eval <js expression> | wait <ms> | profstart | profstop <file.cpuprofile> | logs [regex] (prints and clears console)
import { writeFileSync } from "node:fs";
import http from "node:http";

const PORT = 9555, W = 740, H = 360;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

if (process.argv[2] !== "serve") {
  const body = JSON.stringify(process.argv.slice(2));
  const res = await fetch(`http://127.0.0.1:${PORT}/`, { method: "POST", body });
  process.stdout.write(await res.text());
  process.exit(0);
}

const targets = await (await fetch("http://127.0.0.1:9444/json/list")).json();
const page = targets.find((t) => t.type === "page" && /\/mobile/.test(t.url)) || targets.find((t) => t.type === "page");
const ws = new WebSocket(page.webSocketDebuggerUrl);
let id = 0;
const pending = new Map();
const logs = [];
ws.onmessage = (m) => {
  const d = JSON.parse(m.data);
  if (pending.has(d.id)) { pending.get(d.id)(d); pending.delete(d.id); }
  else if (d.method === "Runtime.consoleAPICalled") logs.push(d.params.type + ": " + d.params.args.map((a) => a.value ?? a.description ?? "").join(" "));
  else if (d.method === "Runtime.exceptionThrown") logs.push("exception: " + (d.params.exceptionDetails.exception?.description ?? d.params.exceptionDetails.text));
};
const call = (method, params = {}) => new Promise((res) => { pending.set(++id, res); ws.send(JSON.stringify({ id, method, params })); });
await new Promise((r) => (ws.onopen = r));
await call("Emulation.setDeviceMetricsOverride", { width: W, height: H, deviceScaleFactor: 2, mobile: true,
  screenOrientation: { type: "landscapePrimary", angle: 90 } });
await call("Emulation.setTouchEmulationEnabled", { enabled: true, maxTouchPoints: 5 });
await call("Emulation.setUserAgentOverride", { userAgent:
  "Mozilla/5.0 (Linux; Android 14; Pixel; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/130.0 Mobile Safari/537.36 EmpiresApp" });
await call("Page.enable");
await call("Runtime.enable");
const touch = (type, pts) => call("Input.dispatchTouchEvent", { type, touchPoints: pts.map(([x, y], i) => ({ x, y, id: i + 1 })) });

async function run(args) {
  const out = [];
  const cmds = [];
  for (let cur = []; ; ) { const a = args.shift(); if (a === undefined || a === "--") { if (cur.length) cmds.push(cur); cur = []; if (a === undefined) break; } else cur.push(a); }
  for (const [cmd, ...a] of cmds) {
    if (cmd === "open") { await call("Page.navigate", { url: a[0] }); await sleep(2000); }
    else if (cmd === "shot") {
      const r = await call("Page.captureScreenshot", { format: "png" });
      writeFileSync(a[0], Buffer.from(r.result.data, "base64")); out.push("saved " + a[0]);
    } else if (cmd === "tap") {
      const [x, y, hold = 90] = a.map(Number);
      await touch("touchStart", [[x, y]]); await sleep(hold); await touch("touchEnd", []);
    } else if (cmd === "drag") {
      const [x1, y1, x2, y2] = a.map(Number);
      await touch("touchStart", [[x1, y1]]);
      for (let i = 1; i <= 12; i++) { await touch("touchMove", [[x1 + (x2 - x1) * i / 12, y1 + (y2 - y1) * i / 12]]); await sleep(16); }
      await touch("touchEnd", []);
    } else if (cmd === "eval") {
      const r = await call("Runtime.evaluate", { expression: a.join(" "), awaitPromise: true, returnByValue: true });
      out.push(JSON.stringify(r.result.result?.value ?? r.result));
    } else if (cmd === "profstart") {
      await call("Profiler.enable"); await call("Profiler.setSamplingInterval", { interval: 1000 }); await call("Profiler.start");
    } else if (cmd === "profstop") {
      const r = await call("Profiler.stop"); writeFileSync(a[0], JSON.stringify(r.result.profile)); out.push("profile saved " + a[0]);
    } else if (cmd === "logs") { out.push(...logs.filter((l) => !a[0] || new RegExp(a[0], "i").test(l))); logs.length = 0;
    } else if (cmd === "wait") await sleep(Number(a[0]));
    else out.push("unknown command " + cmd);
  }
  return out.join("\n") + "\n";
}

http.createServer((req, res) => {
  let b = ""; req.on("data", (c) => (b += c));
  req.on("end", async () => { try { res.end(await run(JSON.parse(b))); } catch (e) { res.end("error: " + e.stack + "\n"); } });
}).listen(PORT, "127.0.0.1", () => console.log("cdp driver ready on", PORT, "page", page.url));
