const { app, BrowserWindow, Menu, protocol, shell } = require('electron');
const path = require('node:path');
const fs = require('node:fs');

const WWW_DIR = path.join(__dirname, 'www');
const ICON_PATH = path.join(__dirname, 'assets', 'app.ico');

protocol.registerSchemesAsPrivileged([
  {
    scheme: 'app',
    privileges: {
      standard: true,
      secure: true,
      supportFetchAPI: true,
      corsEnabled: true,
      stream: true,
    },
  },
]);

function mimeFor(filePath) {
  const ext = path.extname(filePath).toLowerCase();
  if (ext === '.html') return 'text/html; charset=utf-8';
  if (ext === '.js' || ext === '.mjs') return 'application/javascript; charset=utf-8';
  if (ext === '.css') return 'text/css; charset=utf-8';
  if (ext === '.png') return 'image/png';
  if (ext === '.jpg' || ext === '.jpeg') return 'image/jpeg';
  if (ext === '.svg') return 'image/svg+xml';
  if (ext === '.json' || ext === '.webmanifest') return 'application/json; charset=utf-8';
  return 'application/octet-stream';
}

function createWindow() {
  const win = new BrowserWindow({
    width: 1100,
    height: 820,
    minWidth: 420,
    minHeight: 620,
    show: false,
    autoHideMenuBar: true,
    backgroundColor: '#0d1a36',
    icon: ICON_PATH,
    webPreferences: {
      nodeIntegration: false,
      contextIsolation: true,
      sandbox: true,
    },
  });

  win.once('ready-to-show', () => win.show());
  win.webContents.setWindowOpenHandler(({ url }) => {
    if (url.startsWith('https://') || url.startsWith('http://')) {
      shell.openExternal(url);
    }
    return { action: 'deny' };
  });

  win.loadURL('app://maknun/index.html');
  return win;
}

app.setAppUserModelId('com.mustafaajami.maknun.desktop');
app.whenReady().then(() => {
  protocol.handle('app', (req) => {
    const u = new URL(req.url);
    let rel = decodeURIComponent(u.pathname || '/index.html').replace(/^\/+/, '');
    if (!rel) rel = 'index.html';
    const full = path.resolve(WWW_DIR, rel);
    if (!full.startsWith(WWW_DIR) || !fs.existsSync(full)) {
      return new Response('Not Found', { status: 404 });
    }
    return new Response(fs.readFileSync(full), {
      status: 200,
      headers: { 'Content-Type': mimeFor(full) },
    });
  });

  Menu.setApplicationMenu(null);
  createWindow();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});
