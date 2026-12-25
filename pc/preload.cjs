const { contextBridge, ipcRenderer } = require("electron");

contextBridge.exposeInMainWorld("chutkiDesktop", Object.freeze({
  getToken: () => ipcRenderer.invoke("store-session:read"),
  saveToken: token => ipcRenderer.invoke("store-session:write", token),
  clearToken: () => ipcRenderer.invoke("store-session:clear")
}));