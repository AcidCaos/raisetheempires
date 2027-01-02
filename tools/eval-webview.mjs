// Evaluates a JS expression in the game's WebView on the phone and prints the result.
// Usage: node eval-webview.mjs "document.getElementById('perf').textContent"
import { execFileSync } from "node:child_process";

const adb = process.env.LOCALAPPDATA + "/Android/Sdk/platform-tools/adb.exe";
const sock = execFileSync(adb, ["shell", "cat", "/proc/net/unix"]).toString()
  .split("\n").map((l) => l.trim().split(/\s+/).pop()).find((s) => s && s.startsWith("@webview_devtools_remote_"));
if (!sock) throw new Error("no WebView devtools socket: is the app open?");
execFileSync(adb, ["forward", "tcp:9333", "localabstract:" + sock.slice(1)]);
const targets = await (await fetch("http://127.0.0.1:9333/json/list")).json();
const page = targets.find((t) => t.type === "page" && /mobile/.test(t.url)) || targets.find((t) => t.type === "page");
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((r) => (ws.onopen = r));
ws.onmessage = (m) => { const d = JSON.parse(m.data); console.log(JSON.stringify(d.result?.result?.value ?? d)); ws.close(); };
ws.send(JSON.stringify({ id: 1, method: "Runtime.evaluate", params: { expression: process.argv[2], awaitPromise: true, returnByValue: true } }));
