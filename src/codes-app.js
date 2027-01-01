const path = require('node:path');
const { randomInt } = require('node:crypto');
const { BrowserWindow, app, clipboard, globalShortcut, ipcMain, nativeTheme, shell } = require('electron');
const QRCode = require('qrcode');
const codes = require('./codes');
const placement = require('./placement');
const { windowBackground } = require('./theme');
const { createHub } = require('./code-hub');

const CARD_MS = 45 * 1000;
const LEAVING_MS = 8 * 1000;
const AFTER_COPY_MS = 6 * 1000;
const CARD_WIDTH = 320;
const CARD_HEIGHT_LIMITS = [100, 320];
const SHORTCUT = 'Alt+Command+C';
const RELAY_GUIDE = 'https://github.com/rosinghal/focus/blob/main/docs/codes.md#set-up-a-relay';
const FULL_DISK_ACCESS = 'x-apple.systempreferences:com.apple.preference.security?Privacy_AllFiles';
const SETUP_SIZES = {
  connect: { width: 480, height: 540 },
  android: { width: 480, height: 540 },
  iphone: { width: 480, height: 680 },
  mac: { width: 480, height: 480 },
  mail: { width: 480, height: 580 },
};

// The windows, menu items and shortcut for codes. What comes in is decided by the hub.
const createCodesApp = ({ settings, save, preload, renderer, settingsWindow, cornerBounds, onActiveDisplay, inMeeting, isLocked, onChange }) => {
  let shown = null;
  let cardWindow = null;
  let cardHeight = 164;
  let setupWindow = null;
  let pairingId = null;
  let timers = [];

  const isOpen = (win) => win && !win.isDestroyed();
  const webPreferences = { preload, contextIsolation: true, sandbox: true };

  const isHidden = (code) => inMeeting() && !(shown?.revealed && shown.code === code.code);

  const cardView = () => {
    const code = shown && hub.current().find((item) => item.code === shown.code);
    return code
      ? { ...codes.cardView(code, { nowMs: Date.now(), hidden: isHidden(code) }), copied: shown.copied, leaving: shown.leaving }
      : null;
  };

  const refresh = () => {
    if (isOpen(cardWindow)) cardWindow.webContents.send('codes:card', cardView());
    const settingsWin = settingsWindow();
    if (isOpen(settingsWin)) settingsWin.webContents.send('codes:update', hub.status());
    onChange();
  };

  const placeCard = () => {
    if (!isOpen(cardWindow)) return;
    const bounds = cornerBounds({ width: CARD_WIDTH, height: cardHeight });
    if (!placement.sameBounds(cardWindow.getBounds(), bounds)) cardWindow.setBounds(bounds);
  };

  const closeCard = () => {
    timers.forEach(clearTimeout);
    timers = [];
    globalShortcut.unregister(SHORTCUT);
    shown = null;
    const win = cardWindow;
    cardWindow = null;
    if (isOpen(win)) win.destroy();
    refresh();
  };

  const closeAfter = (ms) => {
    timers.forEach(clearTimeout);
    timers = [setTimeout(closeCard, ms)];
    if (ms <= LEAVING_MS) return;
    timers.push(
      setTimeout(() => {
        shown = { ...shown, leaving: true };
        refresh();
      }, ms - LEAVING_MS),
    );
  };

  const copyShown = () => {
    if (!shown) return;
    clipboard.writeText(shown.code);
    shown = { ...shown, copied: true, leaving: false };
    closeAfter(AFTER_COPY_MS);
    refresh();
  };

  const openCard = () => {
    const win = new BrowserWindow({
      ...cornerBounds({ width: CARD_WIDTH, height: cardHeight }),
      show: false,
      frame: false,
      resizable: false,
      minimizable: false,
      maximizable: false,
      fullscreenable: false,
      skipTaskbar: true,
      alwaysOnTop: true,
      backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
      webPreferences,
    });
    cardWindow = win;
    win.setVisibleOnAllWorkspaces(true, { visibleOnFullScreen: true });
    win.on('closed', () => cardWindow === win && closeCard());
    win.once('ready-to-show', () => !win.isDestroyed() && win.showInactive());
    win.loadFile(path.join(renderer, 'codes.html'));
  };

  const announce = ({ code }) => {
    if (isLocked()) return;
    const { showCard, autoCopy } = hub.status();
    if (autoCopy) clipboard.writeText(code);
    shown = { code, copied: autoCopy, leaving: false, revealed: false };
    closeAfter(CARD_MS);
    if (showCard) {
      globalShortcut.register(SHORTCUT, copyShown);
      if (!isOpen(cardWindow)) openCard();
    }
    refresh();
  };

  const hub = createHub({ settings, save, onChange: refresh, onNew: announce });

  const openSetup = (step) => {
    if (isOpen(setupWindow)) setupWindow.destroy();
    const win = new BrowserWindow({
      ...onActiveDisplay(SETUP_SIZES[step]),
      title: 'Focus',
      resizable: false,
      minimizable: false,
      maximizable: false,
      backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
      webPreferences,
    });
    setupWindow = win;
    win.on('closed', () => {
      if (setupWindow !== win) return;
      setupWindow = null;
      if (pairingId) hub.cancelPairing(pairingId);
      pairingId = null;
    });
    win.loadFile(path.join(renderer, 'codes-setup.html'), { query: { step, ...(hub.status().relay ? { relay: '1' } : {}) } });
    app.focus({ steal: true });
  };

  const pair = async ({ kind, name } = {}) => {
    if (!['android', 'iphone', 'mac'].includes(kind)) return { ok: false };
    const result = await hub.pair(kind, name);
    if (!result.ok) return result;
    if (!isOpen(setupWindow)) {
      hub.cancelPairing(result.id);
      return { ok: false };
    }
    pairingId = result.id;
    return kind === 'android'
      ? { ...result, qr: await QRCode.toDataURL(result.text, { margin: 2, width: 480, errorCorrectionLevel: 'L' }) }
      : result;
  };

  const setupActions = {
    connect: hub.connect,
    join: hub.join,
    mail: hub.addMailbox,
    pair,
    check: () => (pairingId ? hub.checkPairing(pairingId) : 'expired'),
    copy: (text) => clipboard.writeText(String(text)),
    guide: () => shell.openExternal(RELAY_GUIDE),
    next: (step) => {
      // Replacing the window during its own call would leave that call unanswered.
      if (SETUP_SIZES[step]) setImmediate(openSetup, step);
    },
  };

  const settingsActions = {
    setup: (step) => SETUP_SIZES[step] && openSetup(step),
    refresh: hub.refresh,
    remove: hub.removeDevice,
    rename: hub.renameDevice,
    'remove-mail': hub.removeMailbox,
    'remove-relay-mail': hub.removeRelayMailbox,
    'move-mail': hub.moveMailbox,
    messages: (on) => hub.setMessages(on === true),
    'full-disk-access': () => shell.openExternal(FULL_DISK_ACCESS),
    showCard: (value) => hub.setOption('showCard', value),
    autoCopy: (value) => hub.setOption('autoCopy', value),
    test: () => hub.sendTest(String(randomInt(1_000_000)).padStart(6, '0')),
    passphrase: () => {
      const passphrase = hub.passphrase();
      if (passphrase) clipboard.writeText(passphrase);
      return { ok: Boolean(passphrase) };
    },
    disconnect: hub.disconnect,
  };

  const registerIpc = () => {
    const from = (event, win) => isOpen(win) && win.webContents === event.sender;
    const act = (actions, name, value) => (Object.hasOwn(actions, name) ? actions[name](value) : null);

    ipcMain.handle('codes:card', (event) => (from(event, cardWindow) ? cardView() : null));
    ipcMain.handle('codes:copy', (event) => from(event, cardWindow) && copyShown());
    ipcMain.handle('codes:show', (event) => {
      if (!from(event, cardWindow) || !shown) return;
      shown = { ...shown, revealed: true };
      refresh();
    });
    ipcMain.handle('codes:resize', (event, height) => {
      if (!from(event, cardWindow) || !Number.isFinite(height)) return;
      const [min, max] = CARD_HEIGHT_LIMITS;
      cardHeight = Math.min(max, Math.max(min, Math.ceil(height)));
      placeCard();
    });
    ipcMain.handle('codes:status', (event) => (from(event, settingsWindow()) ? hub.status() : null));
    ipcMain.handle('codes:action', (event, name, value) => (from(event, settingsWindow()) ? act(settingsActions, name, value) : null));
    ipcMain.handle('codes:setup', (event, name, value) => (from(event, setupWindow) ? act(setupActions, name, value) : null));
  };

  const menu = () => {
    const current = hub.current();
    if (!current.length) return [];
    return [
      { label: 'Codes · click to copy', enabled: false },
      ...current.map((code) => ({
        label: codes.menuLabel(code, { nowMs: Date.now(), hidden: isHidden(code) }),
        click: () => clipboard.writeText(code.code),
      })),
      { type: 'separator' },
    ];
  };

  return {
    start: () => {
      registerIpc();
      hub.start();
    },
    wake: hub.wake,
    refresh,
    menu,
    title: () => (shown && !inMeeting() ? codes.formatCode(shown.code) : null),
    placeCard,
    cardBounds: () => (isOpen(cardWindow) ? cardWindow.getBounds() : null),
    onLock: () => {
      if (shown) closeCard();
      if (isOpen(setupWindow)) setupWindow.destroy();
    },
  };
};

module.exports = { createCodesApp };
