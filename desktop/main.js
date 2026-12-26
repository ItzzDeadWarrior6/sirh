const { app, BrowserWindow, ipcMain, net, safeStorage, session, shell } = require("electron");
const fs = require("fs");
const path = require("path");
const { presence } = require("./discord");
const DEMO = require("./package.json").soniqMode === "demo";
const API = "https://soniq.vampiremart.store/api";
const ORIGIN = new URL(API).origin;
let win, data = {};

const file = () => path.join(app.getPath("userData"), "soniq.json");
const save = () => fs.writeFileSync(file(), JSON.stringify(data));
const token = () => {
  try { return data.token ? safeStorage.decryptString(Buffer.from(data.token, "base64")) : ""; } catch { return ""; }
};

async function api(route, body) {
  const headers = { "Content-Type": "application/json" };
  if (token()) headers.Authorization = `Bearer ${token()}`;
  const reply = await net.fetch(API + route, { method: body ? "POST" : "GET", headers, body: body && JSON.stringify(body) });
  const json = await reply.json().catch(() => null);
  return { status: reply.status, json };
}

ipcMain.handle("state", () => ({ demo: DEMO, signedIn: DEMO || !!token(), email: data.email || "", order: data.order || "", until: data.until || 0 }));
ipcMain.handle("login", async (_, email, password, create) => {
  try {
    const r = await api(create ? "/register" : "/login", { email, password });
    if (r.status === 401 || r.status === 403) return "Wrong email or password";
    if (!r.json?.token) return `Server error ${r.status}`;
    data.token = safeStorage.encryptString(r.json.token).toString("base64");
    data.email = email;
    save();
    return "";
  } catch { return "Can't reach the server"; }
});
ipcMain.handle("logout", () => { data = {}; save(); });
ipcMain.handle("songs", async () => {
  const r = await api("/songs").catch(() => null);
  if (!r || !Array.isArray(r.json)) return null;
  const full = (u) => (u ? new URL(u, API + "/").toString() : "");
  return r.json.map((s) => ({ id: String(s.id), title: String(s.title), artist: String(s.artist || "Unknown artist"), url: full(s.url), art: full(s.art), duration: Number(s.duration) || 0 }));
});
ipcMain.handle("buy", async (_, method) => {
  const r = await api("/checkout", { email: data.email, method }).catch(() => null);
  if (!r?.json?.url?.startsWith("https://")) return r?.json?.error || "Couldn't start the payment";
  data.order = r.json.order;
  save();
  const pay = new BrowserWindow({ parent: win, width: 480, height: 760, autoHideMenuBar: true, webPreferences: { sandbox: true, partition: "pay" } });
  const external = (url) => /^(upi|bitcoin|ethereum|wc):/.test(url) && shell.openExternal(url);
  pay.webContents.setWindowOpenHandler(({ url }) => { external(url); return { action: "deny" }; });
  pay.webContents.on("will-navigate", (e, url) => { if (!url.startsWith("https://")) { e.preventDefault(); external(url); } });
  pay.loadURL(r.json.url);
  return "";
});
ipcMain.handle("presence", (_, song) => presence(song));
ipcMain.handle("status", async () => {
  if (data.order) {
    const r = await api(`/status?order=${encodeURIComponent(data.order)}`).catch(() => null);
    if (r?.json?.paid) { data.until = r.json.until; delete data.order; save(); }
  }
  return { order: data.order || "", until: data.until || 0 };
});

app.whenReady().then(() => {
  try { data = JSON.parse(fs.readFileSync(file(), "utf8")); } catch {}
  // Streamed audio and covers need the login token, only for our own server
  session.defaultSession.webRequest.onBeforeSendHeaders({ urls: [ORIGIN + "/*"] }, (details, done) => {
    if (token()) details.requestHeaders.Authorization = `Bearer ${token()}`;
    done({ requestHeaders: details.requestHeaders });
  });
  win = new BrowserWindow({ width: 1366, height: 800, minWidth: 900, minHeight: 600, backgroundColor: "#000000", autoHideMenuBar: true,
    title: DEMO ? "SONIQ Demo" : "SONIQ", webPreferences: { preload: path.join(__dirname, "preload.js") } });
  win.removeMenu();
  win.webContents.setWindowOpenHandler(() => ({ action: "deny" }));
  win.webContents.on("will-navigate", (e) => e.preventDefault());
  win.loadFile("index.html");
});
app.on("window-all-closed", () => app.quit());
