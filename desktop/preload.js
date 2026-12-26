const { contextBridge, ipcRenderer } = require("electron");
const call = (name) => (...args) => ipcRenderer.invoke(name, ...args);
contextBridge.exposeInMainWorld("soniq", Object.fromEntries(["state", "login", "logout", "songs", "buy", "status", "presence"].map((n) => [n, call(n)])));
