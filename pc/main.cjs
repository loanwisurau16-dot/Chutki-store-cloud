const { app, BrowserWindow, ipcMain, safeStorage, shell } = require("electron");
const fs = require("node:fs/promises");
const path = require("node:path");
const { pathToFileURL } = require("node:url");

const SESSION_FILE = () => path.join(app.getPath("userData"), "store-session.bin");
const APP_PAGE = pathToFileURL(path.join(__dirname, "index.html")).href;

ipcMain.handle("store-session:read", async () => {
  try {
    if (!safeStorage.isEncryptionAvailable()) return null;
    const encrypted = await fs.readFile(SESSION_FILE());
    return safeStorage.decryptString(encrypted);
  } catch {
    return null;
  }
});

ipcMain.handle("store-session:write", async (_event, token) => {
  if (typeof token !== "string" || token.length < 20 || token.length > 6000) {
    throw new Error("Invalid Store session token.");
  }
  if (!safeStorage.isEncryptionAvailable()) {
    throw new Error("Windows secure storage is unavailable. Store login cannot be saved.");
  }
  await fs.mkdir(app.getPath("userData"), { recursive: true });
  const encrypted = safeStorage.encryptString(token);
  await fs.writeFile(SESSION_FILE(), encrypted, { mode: 0o600 });
  return true;
});

ipcMain.handle("store-session:clear", async () => {
  try { await fs.rm(SESSION_FILE(), { force: true }); } catch {}
  return true;
});

function openExternal(url) {
  try {
    const parsed = new URL(url);
    if (parsed.protocol === "https:" || parsed.protocol === "http:" || parsed.protocol === "mailto:" || parsed.protocol === "tel:") {
      void shell.openExternal(url);
    }
  } catch {}
}

function createWindow() {
  const win = new BrowserWindow({
    width: 1480,
    height: 960,
    minWidth: 1120,
    minHeight: 720,
    show: false,
    autoHideMenuBar: true,
    backgroundColor: "#0b1220",
    title: "Chutki Store Desktop",
    webPreferences: {
      preload: path.join(__dirname, "preload.cjs"),
      nodeIntegration: false,
      contextIsolation: true,
      sandbox: true,
      webSecurity: true
    }
  });
  win.once("ready-to-show", () => win.show());
  win.webContents.setWindowOpenHandler(({ url }) => {
    openExternal(url);
    return { action: "deny" };
  });
  win.webContents.on("will-navigate", (event, url) => {
    if (url !== APP_PAGE) {
      event.preventDefault();
      openExternal(url);
    }
  });
  void win.loadURL(APP_PAGE);
}

app.whenReady().then(() => {
  createWindow();
  app.on("activate", () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});
app.on("window-all-closed", () => {
  if (process.platform !== "darwin") app.quit();
});