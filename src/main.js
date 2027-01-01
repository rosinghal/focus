const path = require('node:path');
const { execFile, spawn } = require('node:child_process');
const { readdirSync } = require('node:fs');
const { promisify } = require('node:util');
const { randomBytes, randomInt } = require('node:crypto');
const {
  app,
  BrowserWindow,
  Menu,
  Notification,
  Tray,
  globalShortcut,
  ipcMain,
  nativeImage,
  nativeTheme,
  powerMonitor,
  screen,
  shell,
  systemPreferences,
} = require('electron');
const {
  isInBlockWindow,
  isBypassActive,
  isGraceAvailable,
  shouldLock,
  blockPeriodStart,
  lockHeldUntil,
  nextLockAt,
  isMorningPromptDue,
  clockTime,
  countdownEnd,
  formatCountdown,
  ACTIVE_IDLE_SECONDS,
} = require('./schedule');
const QRCode = require('qrcode');
const unlock = require('./unlock');
const otp = require('./otp');
const whatsapp = require('./whatsapp');
const { isConfigured, applySettings, restrictionChanges, toPublicSettings } = require('./config');
const { createStore } = require('./store');
const placement = require('./placement');
const {
  createUnlockEvent,
  recordEvent,
  usedThisPeriod,
  endActiveUnlock,
  blockDurationMs,
  weeklySummary,
  motivation,
} = require('./history');
const { moonBitmap } = require('./icon');
const { BACKGROUND, windowBackground } = require('./theme');
const blocklist = require('./blocklist');
const pomodoro = require('./pomodoro');
const clickup = require('./clickup');
const activity = require('./activity');
const ai = require('./ai');
const appUpdate = require('./update');
const meeting = require('./meeting');
const report = require('./report');
const nudge = require('./nudge');
const shutdown = require('./shutdown');
const { createCodesApp } = require('./codes-app');

const TICK_MS = 5000;
const TITLE_TICK_MS = 1000;
const WAKE_SETTLE_MS = 1500;
const RELOCK_WARNING_MS = 60 * 1000;
const BLOCK_SCRIPT_TIMEOUT_MS = 4000;
const SHUTDOWN_SCRIPT_TIMEOUT_MS = 20 * 1000;
const PERMISSION_TIMEOUT_MS = 2 * 60 * 1000;
const SHUTDOWN_GIVE_UP_MS = 60 * 1000;
const REOPEN_AFTER_S = 120;
const WAKE_GAP_MS = 60 * 1000;
const PRELOAD = path.join(__dirname, 'preload.js');
const RENDERER = path.join(__dirname, 'renderer');

let store;
let config;
let state = {
  bypassUntil: 0,
  graceUsedAt: 0,
  trackingSince: 0,
  sessionUntil: 0,
  sessionStartedAt: 0,
  sessionMode: '',
  hiddenApps: [],
  pomodoro: null,
  pomodoroSummary: null,
  sessionLog: [],
  morningPromptedAt: 0,
  today: null,
};
let history = [];
let pomodoroLog = [];
let attempts = unlock.NO_FAILURES;
let passcodeRequestedAt = 0;
let otpRecord = null;
let settingsOtp = null;
let whatsappClient = null;
let whatsappQr = null;
let lockWindows = [];
let settingsWindow = null;
let blockedWindow = null;
let quitWindow = null;
let pomodoroWindow = null;
let timerWindow = null;
let reminderWindow = null;
let reportWindow = null;
let reminderShown = null;
let nudgeWindow = null;
let unfocused = nudge.NO_UNFOCUSED;
let meetingEnded = false;
let meetingMisses = 0;
let fullScreenApp = null;
let meetingState = { kind: null, awaySince: 0, presenting: false, fullScreenDismissed: false };
let meetingBrowsers = [];
// Every task shown in the window, since searches run as you type and can resolve out of order.
let pomodoroMatches = new Map();
// Frontmost app and browser tab samples while a pomodoro focuses. Memory only: it goes to DeepSeek at the end and is then dropped.
let activityLog = [];
let clickupClient = null;
let quitAllowed = false;
let sessionOffer = null;
let tray = null;
let codesApp = null;
let relockWarnedFor = 0;
let systemShuttingDown = false;
// Memory only: since when this lock has been up, and when apps were first asked to quit during it.
let lockedSince = 0;
let softShutdownSince = 0;
let lastLockTick = 0;
let shutdownTriedAt = 0;
let shutdownBusy = false;
let shutdownPermissionAsked = false;
let enforcingBlocklist = false;
// What was open when a mode ended gets blocked without offering another mode straight away.
let offersPaused = false;
// Newest release with a DMG for this chip, in memory only; the notification shows once per version per launch.
let availableUpdate = null;
let updateNotified = '';

const run = promisify(execFile);

const inBlockWindow = () => isInBlockWindow(new Date(), config.schedule);
const settingsEditable = () => !isConfigured(config) || !inBlockWindow();
const isLockSender = (event) => lockWindows.some((win) => win.webContents === event.sender);
const isSettingsSender = (event) => settingsWindow?.webContents === event.sender;
const isBlockedSender = (event) => blockedWindow?.webContents === event.sender;
const isQuitSender = (event) => quitWindow?.webContents === event.sender;
const isPomodoroSender = (event) => pomodoroWindow?.webContents === event.sender;
const isTimerSender = (event) => timerWindow?.webContents === event.sender;
const isReminderSender = (event) => reminderWindow?.webContents === event.sender;
const isNudgeSender = (event) => nudgeWindow?.webContents === event.sender;
const isReportSender = (event) => reportWindow?.webContents === event.sender;
const inSession = () => blocklist.isSessionActive(Date.now(), state.sessionUntil);
const runningMode = () => (inSession() ? blocklist.findMode(config, state.sessionMode) : null);
const heldUntil = (now) =>
  runningMode()
    ? lockHeldUntil({ now, schedule: config.schedule, startedAt: state.sessionStartedAt, sessionUntil: state.sessionUntil })
    : 0;
const lockDue = (now) =>
  isConfigured(config) &&
  shouldLock({ now, schedule: config.schedule, bypassUntil: state.bypassUntil }) &&
  !heldUntil(now);
const sessionRules = () => blocklist.sessionRules(runningMode() ?? blocklist.findMode(config, blocklist.ENTERTAINMENT_ID));
const listFolder = (folder) => {
  try {
    return readdirSync(folder);
  } catch {
    return [];
  }
};

const sessionName = () =>
  (blocklist.findMode(config, state.sessionMode) ?? blocklist.findMode(config, blocklist.ENTERTAINMENT_ID)).name;
const pomodoroActive = () => pomodoro.isPomodoroActive(state.pomodoro, Date.now());
const focusing = () => pomodoro.isFocusing(state.pomodoro, Date.now());

const clickupFor = ({ clickupToken: token, clickupTeamId: teamId, clickupListId: listId }) => {
  const key = JSON.stringify([token, teamId, listId]);
  if (clickupClient?.key !== key) clickupClient = { key, ...clickup.createClient({ token, teamId, listId }) };
  return clickupClient;
};

const clickupReady = () => Boolean(config.clickupToken && config.clickupTeamId);
const CLICKUP_SETUP_ERROR = 'Add a ClickUp token and workspace in Settings.';

const passcodeAvailable = () => !usedThisPeriod(history, 'passcode', new Date(), config.schedule);

const whatsappAuthDir = () => path.join(app.getPath('userData'), 'whatsapp-auth');

// Without a recipient there is nobody to send codes to, so the lock screen treats WhatsApp as unlinked.
const lockWhatsAppStatus = () => (config.whatsappRecipient ? whatsappClient.status : 'unlinked');

const sendWhatsAppUpdate = () => {
  const update = { status: lockWhatsAppStatus() };
  lockWindows.forEach((win) => !win.isDestroyed() && win.webContents.send('whatsapp:update', update));
  if (settingsWindow && !settingsWindow.isDestroyed()) {
    const { status } = whatsappClient;
    settingsWindow.webContents.send('whatsapp:update', { status, qr: status === 'qr' ? whatsappQr : null });
  }
};

const updateState = (changes) => {
  state = { ...state, ...changes };
  store.saveState(state);
};

const grantAccess = (type, durationMs) => {
  const now = new Date();
  history = recordEvent(history, createUnlockEvent({ type, now, durationMs, schedule: config.schedule }));
  store.saveHistory(history);
  updateState({ bypassUntil: now.getTime() + durationMs });
  if (durationMs <= RELOCK_WARNING_MS) relockWarnedFor = state.bypassUntil;
  tick();
};

const lockNow = () => {
  const now = Date.now();
  if (!isBypassActive(now, state.bypassUntil)) return;
  history = endActiveUnlock(history, now);
  store.saveHistory(history);
  updateState({ bypassUntil: now });
  tick();
};

const createLockWindow = (display, isPrimary) => {
  const win = new BrowserWindow({
    ...display.bounds,
    show: false,
    frame: false,
    resizable: false,
    movable: false,
    minimizable: false,
    maximizable: false,
    closable: false,
    skipTaskbar: true,
    hasShadow: false,
    alwaysOnTop: true,
    enableLargerThanScreen: true,
    // Native fullscreen moves the window to its own Space, which macOS can leave behind after sleep.
    simpleFullscreen: true,
    backgroundColor: BACKGROUND.dark,
    webPreferences: { preload: PRELOAD, contextIsolation: true, sandbox: true },
  });
  win.setAlwaysOnTop(true, 'screen-saver');
  win.setVisibleOnAllWorkspaces(true, { visibleOnFullScreen: true });
  win.on('close', (event) => event.preventDefault());
  win.isPrimaryLock = isPrimary;
  if (isPrimary) {
    win.setKiosk(true);
    win.on('blur', () => !win.isDestroyed() && win.focus());
  }
  win.once('ready-to-show', () => {
    win.show();
    win.shownOnce = true;
    if (isPrimary) win.focus();
  });
  win.loadFile(path.join(RENDERER, 'lock.html'), {
    query: { role: isPrimary ? 'primary' : 'secondary' },
  });
  return win;
};

const showLock = () => {
  if (lockWindows.length) return;
  settingsWindow?.destroy();
  blockedWindow?.destroy();
  pomodoroWindow?.destroy();
  codesApp.onLock();
  const primaryId = screen.getPrimaryDisplay().id;
  lockWindows = screen
    .getAllDisplays()
    .map((display) => createLockWindow(display, display.id === primaryId));
};

const hideLock = () => {
  lockWindows.forEach((win) => {
    if (win.isDestroyed()) return;
    win.setKiosk(false);
    win.destroy();
  });
  lockWindows = [];
};

const rebuildLock = () => {
  if (!lockWindows.length) return;
  hideLock();
  showLock();
};

const isLockWindowBroken = (win) =>
  win.isDestroyed() ||
  (win.shownOnce && (!win.isVisible() || win.isMinimized() || (win.isPrimaryLock && !win.isKiosk())));

const repairLock = () => {
  if (lockWindows.some(isLockWindowBroken)) rebuildLock();
};

const bringLockToFront = () => {
  const primary = lockWindows.find((win) => !win.isDestroyed() && win.isPrimaryLock);
  if (!primary) return;
  lockWindows.forEach((win) => !win.isDestroyed() && win.moveTop());
  app.focus({ steal: true });
  primary.focus();
};

// Displays and Spaces are re-created on wake, so start from fresh windows rather than trusting the old ones.
const relockAfterWake = () =>
  setTimeout(() => {
    // While shutting down the lock is on its way out; rebuilding it would hold the shutdown up.
    if (systemShuttingDown) return;
    rebuildLock();
    tick();
  }, WAKE_SETTLE_MS);

const activeDisplay = () => screen.getDisplayNearestPoint(screen.getCursorScreenPoint());

const onActiveDisplay = (size) => placement.centered(activeDisplay().workArea, size);

const openSettings = () => {
  if (!settingsEditable()) return;
  if (settingsWindow && !settingsWindow.isDestroyed()) {
    settingsWindow.focus();
    return;
  }
  settingsWindow = new BrowserWindow({
    ...onActiveDisplay({ width: 520, height: 700 }),
    title: 'Focus Settings',
    backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
    resizable: false,
    webPreferences: { preload: PRELOAD, contextIsolation: true, sandbox: true },
  });
  settingsWindow.on('closed', () => (settingsWindow = null));
  settingsWindow.loadFile(path.join(RENDERER, 'settings.html'));
  app.focus({ steal: true });
};

const openReport = () => {
  if (reportWindow && !reportWindow.isDestroyed()) {
    reportWindow.focus();
    return;
  }
  reportWindow = new BrowserWindow({
    ...onActiveDisplay({ width: 420, height: 700 }),
    title: "Today's Report",
    resizable: false,
    maximizable: false,
    backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
    webPreferences: { preload: PRELOAD, contextIsolation: true, sandbox: true },
  });
  reportWindow.on('closed', () => (reportWindow = null));
  reportWindow.loadFile(path.join(RENDERER, 'report.html'));
  app.focus({ steal: true });
};

const currentModes = (now) => [
  ...(focusing() ? ['focus'] : pomodoroActive() ? ['break'] : []),
  ...(inSession() ? [state.sessionMode === blocklist.ENTERTAINMENT_ID ? 'entertainment' : `mode:${state.sessionMode}`] : []),
  ...(meetingState.kind ? ['meeting'] : []),
  ...(isInBlockWindow(now, config.schedule) && isBypassActive(now.getTime(), state.bypassUntil) ? ['unlocked'] : []),
];

const trackToday = (now) => {
  const reading = {
    now: now.getTime(),
    modes: currentModes(now),
    idleSeconds: powerMonitor.getSystemIdleTime(),
    screenLocked: lockWindows.length > 0 || powerMonitor.getSystemIdleState(ACTIVE_IDLE_SECONDS) === 'locked',
  };
  unfocused = nudge.trackUnfocused(unfocused, reading);
  updateState({ today: report.trackTick(state.today, reading) });
};

const todayReport = () => {
  const now = Date.now();
  const today = report.dailyReport({
    day: state.today,
    pomodoroLog,
    sessionLog: state.sessionLog,
    modes: config.modes,
    now,
  });
  return { ...today, week: weeklySummary({ history, schedule: config.schedule, now: new Date(now), trackingSince: state.trackingSince }) };
};

const openQuit = () => {
  if (!isConfigured(config)) {
    quitAllowed = true;
    app.quit();
    return;
  }
  if (quitWindow && !quitWindow.isDestroyed()) {
    quitWindow.focus();
    return;
  }
  quitWindow = new BrowserWindow({
    ...onActiveDisplay({ width: 380, height: 260 }),
    title: 'Quit Focus',
    resizable: false,
    minimizable: false,
    maximizable: false,
    alwaysOnTop: true,
    backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
    webPreferences: { preload: PRELOAD, contextIsolation: true, sandbox: true },
  });
  quitWindow.on('closed', () => (quitWindow = null));
  quitWindow.loadFile(path.join(RENDERER, 'quit.html'));
  app.focus({ steal: true });
};

const openPomodoro = () => {
  if (focusing() || inSession()) return;
  if (pomodoroWindow && !pomodoroWindow.isDestroyed()) {
    pomodoroWindow.focus();
    return;
  }
  pomodoroMatches = new Map();
  pomodoroWindow = new BrowserWindow({
    ...onActiveDisplay({ width: 440, height: 600 }),
    title: 'Pomodoro',
    resizable: false,
    minimizable: false,
    maximizable: false,
    backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
    webPreferences: { preload: PRELOAD, contextIsolation: true, sandbox: true },
  });
  pomodoroWindow.on('closed', () => (pomodoroWindow = null));
  pomodoroWindow.loadFile(path.join(RENDERER, 'pomodoro.html'));
  app.focus({ steal: true });
};

const POMODORO_SHORTCUT = 'Alt+Command+P';

const showPomodoro = () => {
  if (lockWindows.length) return;
  if (pomodoroActive()) showTimer();
  else if (isConfigured(config) && !inSession()) openPomodoro();
};

const TIMER_WIDTH = 300;
const TIMER_MARGIN = 12;
const TIMER_HEIGHT_LIMITS = [60, 400];

// The renderer reports its content height (`timer:resize`), so this is only the size before the first report.
let timerHeight = 108;

const timerView = () => pomodoro.timerView(state.pomodoro, state.pomodoroSummary, Date.now());

const timerBounds = () =>
  placement.topRight(activeDisplay().workArea, { width: TIMER_WIDTH, height: timerHeight }, TIMER_MARGIN);

// Reuses the open timer window so a new pomodoro replaces what it shows.
const showTimer = () => {
  const view = timerView();
  if (timerWindow && !timerWindow.isDestroyed()) {
    timerWindow.setBounds(timerBounds());
    timerWindow.webContents.send('timer:update', view);
    timerWindow.showInactive();
    return;
  }
  timerWindow = new BrowserWindow({
    ...timerBounds(),
    show: false,
    frame: false,
    resizable: false,
    minimizable: false,
    maximizable: false,
    fullscreenable: false,
    skipTaskbar: true,
    alwaysOnTop: true,
    backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
    webPreferences: { preload: PRELOAD, contextIsolation: true, sandbox: true },
  });
  timerWindow.setVisibleOnAllWorkspaces(true, { visibleOnFullScreen: true });
  timerWindow.on('closed', () => (timerWindow = null));
  timerWindow.once('ready-to-show', () => timerWindow.showInactive());
  timerWindow.loadFile(path.join(RENDERER, 'timer.html'));
};

const updateTimer = () => {
  if (!timerWindow || timerWindow.isDestroyed()) return;
  timerWindow.setBounds(timerBounds());
  timerWindow.webContents.send('timer:update', timerView());
};

const finishFocus = (completed) => {
  const samples = activityLog;
  activityLog = [];
  const { log, summary } = pomodoro.finishFocus(state.pomodoro, pomodoroLog, Date.now(), completed);
  pomodoroLog = log;
  store.savePomodoros(pomodoroLog);
  updateState({ pomodoroSummary: summary });
  reviewFocus(summary, samples);
};

// DeepSeek rates the session against the ClickUp task and the activity log; the timer shows it when it arrives.
const reviewFocus = async (summary, samples) => {
  if (!config.aiApiKey) return;
  try {
    const prompt = activity.reviewPrompt({
      task: summary.task,
      timeline: activity.timeline(samples, summary.endedAt),
      focusedMs: summary.focusedMs,
    });
    const review = activity.parseReview(await ai.judge(config.aiApiKey, prompt));
    if (!review) return;
    pomodoroLog = pomodoro.addReview(pomodoroLog, summary.endedAt, review);
    store.savePomodoros(pomodoroLog);
    const current = state.pomodoroSummary;
    if (!current || current.endedAt !== summary.endedAt) return;
    updateState({ pomodoroSummary: { ...current, review } });
    updateTimer();
  } catch {
    // No key, no network or no usable verdict: the summary stays without a review.
  }
};

const startPomodoro = (task) => {
  activityLog = [];
  updateState({ pomodoro: pomodoro.startPomodoro(task, Date.now()), pomodoroSummary: null });
  pomodoroMatches = new Map();
  pomodoroWindow?.destroy();
  showTimer();
  fetchTaskDetails(task);
  tick();
};

// Brings in the task's ClickUp tags and description, so the focus review knows what the task is about.
const fetchTaskDetails = async (task) => {
  if (!config.clickupToken || !task.id) return;
  try {
    const details = await clickupFor(config).getTask(task.id);
    if (state.pomodoro?.task?.id === task.id) {
      updateState({ pomodoro: { ...state.pomodoro, task: { ...state.pomodoro.task, ...details } } });
    }
  } catch {
    // The review falls back to the task name, list and status.
  }
};

const createPomodoroTask = async (input) => {
  const title = String(input ?? '').trim();
  if (!clickup.parseTaskTitle(title).name) return { ok: false, error: 'Give the new task a name, not just tags.' };
  if (!config.clickupListId) return { ok: false, error: 'Set the ClickUp list for new tasks in Settings.' };
  try {
    const task = await clickupFor(config).createTask(title, new Date());
    pomodoroMatches.set(task.id, task);
    return { ok: true, task };
  } catch {
    return { ok: false, error: 'Could not create the ClickUp task. Try again.' };
  }
};

const stopPomodoro = () => {
  if (focusing()) finishFocus(false);
  updateState({ pomodoro: null });
  updateTimer();
  tick();
};

const advancePomodoro = () => {
  const { pomodoro: next, ended } = pomodoro.advancePomodoro(state.pomodoro, Date.now());
  if (!ended) return;
  if (ended === 'focus') finishFocus(true);
  updateState({ pomodoro: next });
  updateTimer();
  if (ended === 'focus') notify(`Pomodoro done: ${state.pomodoro.task.name}. Take a real ${pomodoro.BREAK_MS / 60000}-minute break: stand up, stretch, look away from the screen.`);
  else {
    notify('Break is over. Start another pomodoro when you are ready.');
    showPomodoro();
  }
};

const promptMorningPomodoro = (now) => {
  if (!isConfigured(config) || lockWindows.length || inSession()) return;
  const due = isMorningPromptDue({
    now,
    schedule: config.schedule,
    promptedAt: state.morningPromptedAt,
    idleSeconds: powerMonitor.getSystemIdleTime(),
  });
  if (!due) return;
  updateState({ morningPromptedAt: now.getTime() });
  if (!pomodoroActive()) openPomodoro();
};

const openTask = () => {
  const url = (state.pomodoro ?? state.pomodoroSummary)?.task.url;
  if (/^https:\/\//.test(url ?? '')) shell.openExternal(url);
};

const statusLabel = (now) => {
  if (!isConfigured(config)) return 'Not set up — open Settings';
  if (isBypassActive(now.getTime(), state.bypassUntil) && isInBlockWindow(now, config.schedule)) {
    return `Unlocked until ${clockTime(state.bypassUntil)}`;
  }
  const held = heldUntil(now);
  if (held) return `Locks at ${clockTime(held)}, when ${sessionName()} ends`;
  if (isInBlockWindow(now, config.schedule)) return 'Locked';
  return `Locks at ${clockTime(nextLockAt({ now, schedule: config.schedule, sessionUntil: state.sessionUntil }))}`;
};

const updateTrayTitle = () => {
  const now = new Date();
  const end = isConfigured(config)
    ? countdownEnd({
        now,
        schedule: config.schedule,
        bypassUntil: state.bypassUntil,
        sessionUntil: state.sessionUntil,
        pomodoroUntil: state.pomodoro?.until ?? 0,
      })
    : null;
  const title = codesApp.title() ?? (end ? formatCountdown(end - now.getTime()) : isConfigured(config) ? nudge.unfocusedTitle(unfocused) : '');
  tray.setTitle(title, { fontType: 'monospacedDigit' });
};

const shorten = (text, length = 40) => (text.length > length ? `${text.slice(0, length - 1)}…` : text);

const pomodoroMenu = () => {
  if (!pomodoroActive()) {
    return [
      {
        label: 'Start Pomodoro…',
        enabled: isConfigured(config) && !inSession(),
        accelerator: POMODORO_SHORTCUT,
        registerAccelerator: false,
        click: openPomodoro,
      },
    ];
  }
  const { phase, until, task } = state.pomodoro;
  return phase === 'focus'
    ? [
        { label: `Pomodoro until ${clockTime(until)}: ${shorten(task.name)}`, enabled: false },
        ...(task.url ? [{ label: 'Open Task in ClickUp', click: openTask }] : []),
        { label: 'Stop Pomodoro', click: stopPomodoro },
      ]
    : [
        { label: `Break until ${clockTime(until)}`, enabled: false },
        { label: 'End Break', click: stopPomodoro },
      ];
};

const updateTray = (now) => {
  const editable = settingsEditable();
  const unlocked =
    isConfigured(config) &&
    isInBlockWindow(now, config.schedule) &&
    isBypassActive(now.getTime(), state.bypassUntil);
  tray.setToolTip(`Focus — ${statusLabel(now)}`);
  tray.setContextMenu(
    Menu.buildFromTemplate([
      ...codesApp.menu(),
      { label: statusLabel(now), enabled: false },
      ...(unlocked ? [{ label: 'Lock Now', click: lockNow }] : []),
      ...(inSession()
        ? [
            { type: 'separator' },
            {
              label: `${sessionName()} until ${clockTime(state.sessionUntil)}`,
              enabled: false,
            },
            { label: `End ${sessionName()}`, click: endSession },
          ]
        : [
            { type: 'separator' },
            {
              label: 'Start Mode',
              enabled: isConfigured(config) && !focusing(),
              submenu: blocklist.allModes(config).map((mode) => ({
                label: mode.name,
                submenu: blocklist.SESSION_CHOICES_MIN.map((minutes) => ({
                  label: `${minutes} minutes`,
                  click: () => startModeSession(mode.id, minutes),
                })),
              })),
            },
          ]),
      ...(meetingState.kind
        ? [
            { type: 'separator' },
            { label: `Meeting mode: ${meeting.MEETING_NAMES[meetingState.kind]}`, enabled: false },
            {
              label: 'Presenting (pause reminders)',
              type: 'checkbox',
              checked: meetingState.presenting,
              click: (item) => setPresenting(item.checked),
            },
          ]
        : []),
      { type: 'separator' },
      ...pomodoroMenu(),
      { type: 'separator' },
      { label: "Today's Report…", click: openReport },
      availableUpdate
        ? { label: `Update to ${availableUpdate.version}…`, click: () => shell.openExternal(availableUpdate.url) }
        : { label: 'Check for Updates…', click: () => checkForUpdate(true) },
      { label: 'Settings…', enabled: editable, click: openSettings },
      { type: 'separator' },
      { label: editable ? 'Quit…' : 'Quit (disabled during sleep hours)', enabled: editable, click: () => app.quit() },
    ]),
  );
};

const notify = (body) => Notification.isSupported() && new Notification({ title: 'Focus', body }).show();

const checkForUpdate = async (manual = false) => {
  try {
    availableUpdate = appUpdate.newestUpdate(app.getVersion(), await appUpdate.fetchReleases(), process.arch);
  } catch {
    if (manual) notify('Could not check for updates. Check your connection.');
    return;
  }
  if (availableUpdate && (manual || updateNotified !== availableUpdate.version)) {
    updateNotified = availableUpdate.version;
    notify(`Focus ${availableUpdate.version} is available. Open the menu bar icon to download it.`);
  } else if (!availableUpdate && manual) notify(`Focus ${app.getVersion()} is up to date.`);
  updateTray(new Date());
};

const warnBeforeRelock = (now) => {
  const held = heldUntil(now);
  const until = Math.max(held, state.bypassUntil);
  const remaining = until - now.getTime();
  if (remaining <= 0 || remaining > RELOCK_WARNING_MS || relockWarnedFor === until) return;
  if (!isInBlockWindow(new Date(until), config.schedule)) return;
  relockWarnedFor = until;
  notify(held ? `${sessionName()} ends in 1 minute, then Focus locks. Save your work.` : 'Locking again in 1 minute. Save your work.');
};

const showBlockedWindow = (query) => {
  if (lockWindows.length) return;
  if (blockedWindow && !blockedWindow.isDestroyed() && blockedWindow.query === JSON.stringify(query)) {
    blockedWindow.focus();
    return;
  }
  blockedWindow?.destroy();
  blockedWindow = new BrowserWindow({
    ...onActiveDisplay({ width: 420, height: 340 }),
    title: 'Focus',
    resizable: false,
    minimizable: false,
    maximizable: false,
    alwaysOnTop: true,
    backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
    webPreferences: { preload: PRELOAD, contextIsolation: true, sandbox: true },
  });
  blockedWindow.query = JSON.stringify(query);
  blockedWindow.on('closed', () => (blockedWindow = null));
  blockedWindow.loadFile(path.join(RENDERER, 'blocked.html'), { query });
  app.focus({ steal: true });
};

const sessionStatsQuery = () => {
  const { sessions, minutes } = blocklist.sessionStats(state.sessionLog, Date.now());
  return { todaySessions: String(sessions), todayMinutes: String(minutes) };
};

const offerSession = (mode, name, appPath = null) => {
  sessionOffer = { modeId: mode.id, appPath };
  showBlockedWindow({
    kind: 'offer',
    name,
    modeName: mode.name,
    choices: blocklist.SESSION_CHOICES_MIN.join(','),
    ...(mode.id === blocklist.ENTERTAINMENT_ID ? sessionStatsQuery() : {}),
  });
};

const beginSession = (mode, minutes, appPath = null) => {
  const now = Date.now();
  const durationMs = minutes * 60 * 1000;
  updateState({
    sessionUntil: now + durationMs,
    sessionStartedAt: now,
    sessionMode: mode.id,
    ...(mode.id === blocklist.ENTERTAINMENT_ID ? { sessionLog: blocklist.logSession(state.sessionLog, now, now + durationMs) } : {}),
  });
  if (appPath) run('open', [appPath]).catch(() => {});
  sessionOffer = null;
  tick();
};

const startSession = (minutes) => {
  const mode = blocklist.findMode(config, sessionOffer.modeId);
  if (mode) beginSession(mode, minutes, sessionOffer.appPath);
};

const startModeSession = (id, minutes) => {
  const mode = blocklist.findMode(config, id);
  if (!mode || inSession() || focusing() || !isConfigured(config)) return false;
  blockedWindow?.destroy();
  beginSession(mode, minutes);
  return true;
};

const endSession = () => {
  const name = sessionName();
  updateState({
    sessionUntil: 0,
    ...(state.sessionMode === blocklist.ENTERTAINMENT_ID ? { sessionLog: blocklist.endSessionLog(state.sessionLog, Date.now()) } : {}),
  });
  offersPaused = true;
  notify(lockDue(new Date()) ? `${name} is over. Sleep hours start now.` : `${name} is over. Its sites and apps are back to normal.`);
  tick();
};

const quitBlockedApps = (processes, offer) =>
  blocklist.blockedProcesses(processes, blocklist.enforcedBlocks(config, runningMode()).apps).forEach((proc) => {
    try {
      process.kill(proc.pid);
      const mode = blocklist.offeringMode(config, 'app', proc.name);
      if (offer && mode) offerSession(mode, proc.name, blocklist.appBundlePath(proc.path));
    } catch {}
  });

const hideOtherApps = async () => {
  const script = blocklist.hideAppsScript(sessionRules().apps);
  const { stdout } = await run('osascript', ['-l', 'JavaScript', '-e', script], { timeout: BLOCK_SCRIPT_TIMEOUT_MS });
  const hidden = blocklist.parseScriptList(stdout);
  if (!hidden.length) return;
  updateState({ hiddenApps: [...new Set([...state.hiddenApps, ...hidden])] });
  showBlockedWindow({
    kind: 'notice',
    modeName: sessionName(),
    until: clockTime(state.sessionUntil),
    ...(state.sessionMode === blocklist.ENTERTAINMENT_ID ? sessionStatsQuery() : {}),
  });
};

// Each browser asks once for Automation permission; until it is granted the script fails and is skipped.
const unhideApps = async () => {
  if (!state.hiddenApps.length) return;
  const script = blocklist.unhideAppsScript(state.hiddenApps);
  await run('osascript', ['-l', 'JavaScript', '-e', script], { timeout: BLOCK_SCRIPT_TIMEOUT_MS });
  updateState({ hiddenApps: [] });
};

const enforceTabs = async (processes, session, offer) => {
  const running = runningMode();
  const { sites, page } = session
    ? sessionRules()
    : { sites: blocklist.enforcedBlocks(config, running).sites, page: null };
  const hints = session ? {} : blocklist.blockedHints(config, running, sites);
  for (const browser of blocklist.runningBrowsers(processes)) {
    const script = blocklist.enforceTabsScript(browser, sites, page, hints);
    const { stdout } = await run('osascript', ['-l', 'JavaScript', '-e', script], {
      timeout: BLOCK_SCRIPT_TIMEOUT_MS,
    }).catch(() => ({ stdout: '' }));
    const [site] = blocklist.parseScriptList(stdout);
    const mode = site && blocklist.offeringMode(config, 'site', site);
    if (mode && offer) offerSession(mode, site);
  }
};

const REMINDER_SIZE = { width: 300, height: 124 };

// Small windows stack in the corner: the timer, then a code, then a reminder or nudge.
const cornerBounds = (size) => {
  const below = timerWindow && !timerWindow.isDestroyed() ? timerWindow.getBounds() : null;
  return placement.topRight(activeDisplay().workArea, size, TIMER_MARGIN, below);
};

const reminderBounds = () => {
  const below = codesApp.cardBounds() ?? (timerWindow && !timerWindow.isDestroyed() ? timerWindow.getBounds() : null);
  return placement.topRight(activeDisplay().workArea, REMINDER_SIZE, TIMER_MARGIN, below);
};

const moveTo = (win, bounds) => {
  if (win && !win.isDestroyed() && !placement.sameBounds(win.getBounds(), bounds)) win.setBounds(bounds);
};

const followCursor = () => {
  if (timerWindow && !timerWindow.isDestroyed()) moveTo(timerWindow, timerBounds());
  codesApp.placeCard();
  if (reminderWindow && !reminderWindow.isDestroyed()) moveTo(reminderWindow, reminderBounds());
  if (nudgeWindow && !nudgeWindow.isDestroyed()) moveTo(nudgeWindow, reminderBounds());
};

const showReminder = (kind) => {
  if (reminderWindow && !reminderWindow.isDestroyed() && reminderShown === kind) return;
  hideReminder();
  const win = new BrowserWindow({
    ...reminderBounds(),
    show: false,
    frame: false,
    resizable: false,
    minimizable: false,
    maximizable: false,
    fullscreenable: false,
    skipTaskbar: true,
    alwaysOnTop: true,
    backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
    webPreferences: { preload: PRELOAD, contextIsolation: true, sandbox: true },
  });
  reminderWindow = win;
  reminderShown = kind;
  win.setVisibleOnAllWorkspaces(true, { visibleOnFullScreen: true });
  // Closing the away reminder yourself snoozes it for another minute away; closing the tip ends it for this meeting.
  win.on('closed', () => {
    if (reminderWindow !== win) return;
    reminderWindow = null;
    reminderShown = null;
    meetingState =
      kind === 'fullscreen'
        ? { ...meetingState, fullScreenDismissed: true }
        : { ...meetingState, awaySince: meetingState.awaySince && Date.now() };
  });
  win.once('ready-to-show', () => win.showInactive());
  win.loadFile(path.join(RENDERER, 'reminder.html'), { query: { kind } });
};

const hideReminder = () => {
  const win = reminderWindow;
  reminderWindow = null;
  reminderShown = null;
  win?.destroy();
};

const setPresenting = (presenting) => {
  meetingState = { ...meetingState, presenting, awaySince: 0 };
  hideReminder();
  updateTray(new Date());
};

const backToMeeting = (browsers) => {
  hideReminder();
  meetingState = { ...meetingState, awaySince: meetingState.awaySince && Date.now() };
  if (meetingState.kind === 'zoom') return run('open', ['-a', meeting.ZOOM_APP]).catch(() => {});
  const script = meeting.focusMeetScript(browsers);
  return run('osascript', ['-l', 'JavaScript', '-e', script], { timeout: BLOCK_SCRIPT_TIMEOUT_MS }).catch(() => {});
};

const goFullScreen = async () => {
  if (!fullScreenApp) return { ok: false };
  if (!systemPreferences.isTrustedAccessibilityClient(true)) return { ok: false, reason: 'permission' };
  const { stdout } = await run('osascript', ['-l', 'JavaScript', '-e', meeting.fullScreenScript(fullScreenApp)], {
    timeout: BLOCK_SCRIPT_TIMEOUT_MS,
  }).catch(() => ({ stdout: '' }));
  if (stdout.trim() !== 'ok') return { ok: false };
  hideReminder();
  return { ok: true };
};

let nudgeKind = null;

const showNudge = (kind) => {
  if (nudgeWindow && !nudgeWindow.isDestroyed()) return;
  nudgeKind = kind;
  const win = new BrowserWindow({
    ...reminderBounds(),
    show: false,
    frame: false,
    resizable: false,
    minimizable: false,
    maximizable: false,
    fullscreenable: false,
    skipTaskbar: true,
    alwaysOnTop: true,
    backgroundColor: windowBackground(nativeTheme.shouldUseDarkColors),
    webPreferences: { preload: PRELOAD, contextIsolation: true, sandbox: true },
  });
  nudgeWindow = win;
  win.setVisibleOnAllWorkspaces(true, { visibleOnFullScreen: true });
  win.on('closed', () => {
    if (nudgeWindow === win) nudgeWindow = null;
  });
  win.once('ready-to-show', () => win.showInactive());
  win.loadFile(path.join(RENDERER, 'nudge.html'));
};

const hideNudge = () => {
  const win = nudgeWindow;
  nudgeWindow = null;
  win?.destroy();
};

// Never during a meeting, a mode or the lock; a meeting that just ended gets one offer straight away.
const updateNudge = () => {
  const afterMeeting = meetingEnded;
  meetingEnded = false;
  const pickerOpen = pomodoroWindow && !pomodoroWindow.isDestroyed();
  const allowed =
    isConfigured(config) && !lockWindows.length && !meetingState.kind && !pomodoroActive() && !inSession() && !pickerOpen;
  if (!allowed) return hideNudge();
  if (!afterMeeting && !nudge.isNudgeDue(unfocused)) return;
  unfocused = nudge.markNudged(unfocused);
  showNudge(afterMeeting ? 'meeting' : 'idle');
};

let activityScanning = false;

// Samples the frontmost app and browser tab only while a pomodoro is focusing, so one extra AppleScript each tick.
const recordActivity = async (processes) => {
  if (!focusing() || lockWindows.length || activityScanning) return;
  activityScanning = true;
  try {
    const { stdout } = await run(
      'osascript',
      ['-l', 'JavaScript', '-e', activity.scanScript(blocklist.runningBrowsers(processes))],
      { timeout: BLOCK_SCRIPT_TIMEOUT_MS },
    ).catch(() => ({ stdout: '' }));
    const sample = activity.toSample(activity.parseScan(stdout));
    if (sample) activityLog = activity.addSample(activityLog, { ...sample, at: Date.now() });
  } finally {
    activityScanning = false;
  }
};

const watchMeeting = async (processes) => {
  const browsers = blocklist.runningBrowsers(processes);
  const scan = await run('osascript', ['-l', 'JavaScript', '-e', meeting.scanScript(browsers, { accessibility: systemPreferences.isTrustedAccessibilityClient(false) })], {
    timeout: BLOCK_SCRIPT_TIMEOUT_MS,
  })
    .then(({ stdout }) => meeting.parseScan(stdout))
    .catch(() => meeting.NO_SCAN);
  const locked = lockWindows.length > 0;
  const settled = locked
    ? { kind: null, misses: 0 }
    : meeting.settleKind(meetingState.kind, meeting.meetingKind(processes, scan), meetingMisses);
  const { kind } = settled;
  meetingMisses = settled.misses;
  if (kind !== meetingState.kind) {
    if (kind) hideNudge();
    else if (!locked) meetingEnded = true;
    meetingState = { kind, awaySince: 0, presenting: false, fullScreenDismissed: false };
    // Hides or shows the digits of an open code card, and updates the tray.
    codesApp.refresh();
  }
  const now = Date.now();
  const away = meeting.isAway(kind, scan);
  meetingState = { ...meetingState, awaySince: meeting.awaySince(meetingState.awaySince, { ...meetingState, away }, now) };
  meetingBrowsers = browsers;
  const reminder = meeting.reminderKind(meetingState, scan, now);
  // Clicking the tip makes Focus frontmost, so remember which app the meeting is in now.
  if (reminder === 'fullscreen') fullScreenApp = scan.front;
  if (reminder) showReminder(reminder);
  else if (!meetingState.awaySince || reminderShown === 'fullscreen') hideReminder();
};

const enforceBlocklist = async () => {
  if (enforcingBlocklist || process.platform !== 'darwin' || !isConfigured(config)) return;
  enforcingBlocklist = true;
  const session = runningMode()?.kind === 'allow';
  try {
    const { stdout } = await run('ps', ['-axo', 'pid=,comm=']);
    const processes = blocklist.runningApps(stdout);
    const offer = !inSession() && !offersPaused && !focusing();
    if (session) await hideOtherApps().catch(() => {});
    else {
      quitBlockedApps(processes, offer);
      await unhideApps().catch(() => {});
    }
    await enforceTabs(processes, session, offer);
    if (!session) offersPaused = false;
    await recordActivity(processes);
    await watchMeeting(processes);
  } catch {
    // ps failed; try again next tick.
  } finally {
    enforcingBlocklist = false;
  }
};

const runJxa = (script, timeout = SHUTDOWN_SCRIPT_TIMEOUT_MS) =>
  run('osascript', ['-l', 'JavaScript', '-e', script], { timeout });

// A dev copy must never turn off the machine it is being tested on.
const canShutDown = () => process.platform === 'darwin' && app.isPackaged;

// The lock would cover macOS's permission prompt, so ask while the Mac is in use.
const askShutdownPermission = () => {
  if (shutdownPermissionAsked || !canShutDown() || !isConfigured(config)) return;
  shutdownPermissionAsked = true;
  runJxa(shutdown.PERMISSION_SCRIPT, PERMISSION_TIMEOUT_MS).catch(() =>
    notify("Focus can't shut down this Mac at night. Allow System Events for Focus in System Settings › Privacy & Security › Automation."),
  );
};

// Ticks stop while the Mac sleeps and can restart before the resume event, so a gap between them counts as a wake.
const trackLock = (locked, now) => {
  const woke = now.getTime() - lastLockTick > WAKE_GAP_MS;
  lastLockTick = now.getTime();
  if (!locked || woke) lockedSince = softShutdownSince = 0;
  if (locked && !lockedSince) lockedSince = now.getTime();
};

const shutdownTimes = (now) => {
  const periodStart = blockPeriodStart(now, config.schedule);
  if (!canShutDown() || periodStart === null) return null;
  const periodEnd = periodStart + blockDurationMs(config.schedule);
  return shutdown.shutdownTimes({ periodStart, periodEnd, lockedSince, softSince: softShutdownSince });
};

const turnOff = async () => {
  systemShuttingDown = true;
  // Kiosk mode disables logging out and shutting down.
  lockWindows.forEach((win) => !win.isDestroyed() && win.isPrimaryLock && win.setKiosk(false));
  // If something cancels the shutdown after Focus has quit, this brings the lock back.
  const bundle = path.resolve(process.execPath, '../../..');
  spawn('/bin/sh', ['-c', `sleep ${REOPEN_AFTER_S}; open "$0"`, bundle], { detached: true, stdio: 'ignore' }).unref();
  const giveUp = () => {
    systemShuttingDown = false;
    rebuildLock();
  };
  try {
    await runJxa(shutdown.SHUTDOWN_SCRIPT);
    setTimeout(giveUp, SHUTDOWN_GIVE_UP_MS);
  } catch {
    giveUp();
  }
};

const enforceShutdown = async (now) => {
  if (!canShutDown() || shutdownBusy || systemShuttingDown || now.getTime() - shutdownTriedAt < shutdown.RETRY_MS) return;
  const step = shutdown.shutdownStep({
    now: now.getTime(),
    periodStart: blockPeriodStart(now, config.schedule),
    lockedSince,
    softSince: softShutdownSince,
  });
  if (!step) return;
  shutdownBusy = true;
  shutdownTriedAt = now.getTime();
  try {
    // Without permission to shut down, closing apps would only lose work.
    await runJxa(shutdown.PERMISSION_SCRIPT);
    if (!lockedSince) return;
    if (!softShutdownSince) softShutdownSince = now.getTime();
    const { stdout } = await runJxa(shutdown.quitAppsScript(step === 'force', process.pid));
    const open = JSON.parse(stdout);
    // A normal shutdown waits for a pass that finds nothing open, so no app can cancel it.
    if (lockedSince && (step === 'force' || !open.length)) await turnOff();
  } catch {
    // Not permitted or timed out; the next pass tries again.
  } finally {
    shutdownBusy = false;
  }
};

const tick = () => {
  const now = new Date();
  if ((state.sessionUntil && !inSession()) || (inSession() && !runningMode())) endSession();
  advancePomodoro();
  const locked = lockDue(now);
  trackLock(locked, now);
  if (locked) {
    if (!systemShuttingDown) {
      showLock();
      repairLock();
    }
    enforceShutdown(now);
  } else {
    hideLock();
    askShutdownPermission();
  }
  warnBeforeRelock(now);
  trackToday(now);
  updateTray(now);
  updateTrayTitle();
  enforceBlocklist();
  promptMorningPomodoro(now);
  updateNudge();
  followCursor();
};

const createTray = () => {
  const isMac = process.platform === 'darwin';
  const color = isMac ? [0, 0, 0] : [138, 180, 248];
  const icon = nativeImage.createFromBitmap(moonBitmap(16, color), { width: 16, height: 16 });
  icon.addRepresentation({ scaleFactor: 2, width: 32, height: 32, buffer: moonBitmap(32, color) });
  if (isMac) icon.setTemplateImage(true);
  tray = new Tray(icon);
};

const lockoutError = (waitMs) => `Too many attempts. Try again in ${Math.ceil(waitMs / 1000)}s.`;

const passcodeErrors = (input) => {
  const waitMs = unlock.lockoutRemainingMs(attempts, Date.now());
  if (waitMs > 0) return [lockoutError(waitMs)];
  const check = unlock.checkPasscode(config.passcode, String(input ?? ''), attempts, Date.now());
  attempts = check.attempts;
  if (check.reason === 'locked-out') return [lockoutError(check.waitMs)];
  if (check.ok) return null;
  return [`Wrong passcode. ${check.attemptsLeft} attempt${check.attemptsLeft === 1 ? '' : 's'} left.`];
};

const whatsappAvailable = () => whatsappClient.status === 'linked' && Boolean(config.whatsappRecipient);

const otpErrors = (input, changes) => {
  const now = Date.now();
  if (!otp.isOtpActive(settingsOtp?.record, now)) return ['The code expired. Send a new one.'];
  if (settingsOtp.changesKey !== JSON.stringify(changes)) return ['The settings changed. Send a new code.'];
  const check = unlock.checkCode(() => otp.otpMatches(settingsOtp.record, String(input), now), attempts, now);
  attempts = check.attempts;
  if (check.reason === 'locked-out') return [lockoutError(check.waitMs)];
  if (check.ok) return null;
  return [`Wrong code. ${check.attemptsLeft} attempt${check.attemptsLeft === 1 ? '' : 's'} left.`];
};

// Loosening needs a WhatsApp code; the passcode is the backup only while WhatsApp isn't linked.
const looseningErrors = (input, changes) => {
  if (input.otp) return otpErrors(input.otp, changes);
  if (input.currentPasscode && !whatsappAvailable()) return passcodeErrors(input.currentPasscode);
  return [];
};

const UNLINK_CHANGES = ['Unlink WhatsApp'];

const pendingSettings = (input) => {
  const { config: next, errors } = applySettings(config, input, randomBytes(16).toString('hex'));
  return errors.length ? { errors } : { next, changes: restrictionChanges(config, next) };
};

const approvalChanges = (input) => (input?.unlink ? { changes: UNLINK_CHANGES } : pendingSettings(input));

const registerIpc = () => {
  ipcMain.handle('lock:status', (event) => {
    if (!isLockSender(event)) return null;
    const week = weeklySummary({
      history,
      schedule: config.schedule,
      now: new Date(),
      trackingSince: state.trackingSince,
    });
    return {
      week,
      motivation: motivation(week),
      unlocksAt: config.schedule.end,
      shutdown: shutdownTimes(new Date()),
      graceAvailable: isGraceAvailable({ now: new Date(), schedule: config.schedule, graceUsedAt: state.graceUsedAt }),
      bypassMinutes: unlock.BYPASS_MS / 60000,
      lockoutMs: unlock.lockoutRemainingMs(attempts, Date.now()),
      passcodeAvailable: passcodeAvailable(),
      whatsappStatus: lockWhatsAppStatus(),
      whatsappRecipient: config.whatsappRecipient,
      otpLength: otp.OTP_LENGTH,
      otpPending: otp.isOtpActive(otpRecord, Date.now()),
      resendMs: otp.resendRemainingMs(otpRecord, Date.now()),
    };
  });

  ipcMain.handle('lock:grace', (event) => {
    if (!isLockSender(event)) return { ok: false };
    const now = new Date();
    if (!isGraceAvailable({ now, schedule: config.schedule, graceUsedAt: state.graceUsedAt })) {
      return { ok: false, error: 'One More Minute was already used tonight.' };
    }
    updateState({ graceUsedAt: now.getTime() });
    grantAccess('grace', unlock.GRACE_MS);
    return { ok: true };
  });

  ipcMain.handle('lock:request-passcode', (event) => {
    if (!isLockSender(event) || !passcodeAvailable()) return null;
    passcodeRequestedAt = Date.now();
    return { waitMs: unlock.PASSCODE_DELAY_MS };
  });

  ipcMain.handle('lock:passcode', (event, input) => {
    if (!isLockSender(event)) return { ok: false };
    if (!passcodeAvailable()) return { ok: false, reason: 'used' };
    const delayMs = unlock.passcodeDelayRemainingMs(passcodeRequestedAt, Date.now());
    if (delayMs > 0) return { ok: false, reason: 'too-soon', waitMs: delayMs };
    const result = unlock.checkPasscode(config.passcode, String(input), attempts, Date.now());
    attempts = result.attempts;
    if (result.ok) {
      passcodeRequestedAt = 0;
      grantAccess('passcode', unlock.BYPASS_MS);
    }
    return { ok: result.ok, reason: result.reason, attemptsLeft: result.attemptsLeft, waitMs: result.waitMs };
  });

  ipcMain.handle('lock:send-otp', async (event) => {
    if (!isLockSender(event)) return { ok: false };
    const now = Date.now();
    if (passcodeAvailable()) return { ok: false, error: 'Use your passcode first.' };
    if (!whatsappAvailable()) return { ok: false, error: 'WhatsApp is not connected.' };
    const resendMs = otp.resendRemainingMs(otpRecord, now);
    if (resendMs > 0) return { ok: false, error: 'Code already sent.', resendMs };
    const code = otp.formatOtp(randomInt(10 ** otp.OTP_LENGTH));
    try {
      await whatsappClient.sendText(config.whatsappRecipient, otp.otpMessage(code, unlock.BYPASS_MS / 60000));
    } catch {
      return { ok: false, error: 'Could not send the WhatsApp message. Try again.' };
    }
    otpRecord = otp.createOtpRecord(code, randomBytes(16).toString('hex'), now);
    return { ok: true, resendMs: otp.RESEND_COOLDOWN_MS };
  });

  ipcMain.handle('lock:otp', (event, input) => {
    if (!isLockSender(event)) return { ok: false };
    const now = Date.now();
    if (!otp.isOtpActive(otpRecord, now)) return { ok: false, reason: 'expired' };
    const result = unlock.checkCode(() => otp.otpMatches(otpRecord, String(input), now), attempts, now);
    attempts = result.attempts;
    if (result.ok) {
      otpRecord = null;
      grantAccess('whatsapp', unlock.BYPASS_MS);
    }
    return { ok: result.ok, reason: result.reason, attemptsLeft: result.attemptsLeft, waitMs: result.waitMs };
  });

  ipcMain.handle('blocked:start-session', (event, minutes) => {
    if (!isBlockedSender(event) || inSession() || focusing() || !sessionOffer) return { ok: false };
    if (!blocklist.SESSION_CHOICES_MIN.includes(minutes)) return { ok: false };
    startSession(minutes);
    return { ok: true };
  });

  ipcMain.handle('reminder:status', (event) =>
    isReminderSender(event) && meetingState.kind
      ? {
          meeting: meeting.MEETING_NAMES[meetingState.kind],
          kind: reminderShown,
          keys: meeting.FULL_SCREEN_KEYS[meetingState.kind],
        }
      : null,
  );

  ipcMain.handle('reminder:back', (event) => {
    if (isReminderSender(event)) backToMeeting(meetingBrowsers);
  });

  ipcMain.handle('reminder:fullscreen', (event) => (isReminderSender(event) ? goFullScreen() : { ok: false }));

  ipcMain.handle('reminder:presenting', (event) => {
    if (isReminderSender(event)) setPresenting(true);
  });

  ipcMain.handle('nudge:status', (event) =>
    isNudgeSender(event) ? { kind: nudgeKind, minutes: nudge.unfocusedMinutes(unfocused) } : null,
  );

  ipcMain.handle('nudge:start', (event) => {
    if (!isNudgeSender(event)) return;
    hideNudge();
    showPomodoro();
  });

  ipcMain.handle('timer:status', (event) => (isTimerSender(event) ? timerView() : null));

  ipcMain.handle('timer:resize', (event, height) => {
    if (!isTimerSender(event) || !Number.isFinite(height)) return;
    const [min, max] = TIMER_HEIGHT_LIMITS;
    timerHeight = Math.min(max, Math.max(min, Math.ceil(height)));
    timerWindow.setBounds(timerBounds());
  });

  ipcMain.handle('timer:open-task', (event) => {
    if (isTimerSender(event)) openTask();
  });

  ipcMain.handle('timer:complete-task', async (event) => {
    const summary = state.pomodoroSummary;
    if (!isTimerSender(event) || !summary?.task.id || !config.clickupToken) return { ok: false, error: 'Nothing to complete.' };
    try {
      await clickupFor(config).completeTask(summary.task.id);
    } catch (error) {
      return {
        ok: false,
        error:
          error.message === 'no-closing-status'
            ? 'Its list has no closed status.'
            : "Couldn't update ClickUp. Try again.",
      };
    }
    if (state.pomodoroSummary === summary) {
      updateState({ pomodoroSummary: { ...summary, taskCompleted: true } });
      updateTimer();
    }
    return { ok: true };
  });

  ipcMain.handle('pomodoro:status', (event) => {
    if (!isPomodoroSender(event)) return null;
    return { clickupReady: clickupReady(), canCreate: clickupReady() && Boolean(config.clickupListId) };
  });

  ipcMain.handle('pomodoro:search', async (event, query, fresh) => {
    if (!isPomodoroSender(event) || !clickupReady()) return { ok: false, error: CLICKUP_SETUP_ERROR };
    const now = new Date();
    try {
      const client = clickupFor(config);
      if (fresh) client.refresh();
      const tasks = await client.searchTasks(String(query ?? ''), now);
      tasks.forEach((task) => pomodoroMatches.set(task.id, task));
      return { ok: true, tasks: tasks.map((task) => clickup.toListItem(task, now)) };
    } catch {
      return { ok: false, error: 'Could not reach ClickUp. Check the token and your connection.' };
    }
  });

  ipcMain.handle('pomodoro:start', async (event, input = {}) => {
    if (!isPomodoroSender(event)) return { ok: false };
    if (focusing() || inSession()) return { ok: false, error: 'Finish the current mode first.' };
    const typed = String(input.goal ?? '').trim();
    const goal = clickup.parseTaskTitle(typed).name;
    if (typed && !goal) return { ok: false, error: 'Give it a name, not just tags.' };
    if (goal) {
      startPomodoro({ id: '', name: goal });
      return { ok: true };
    }
    if (!clickupReady()) return { ok: false, error: CLICKUP_SETUP_ERROR };
    const picked = pomodoroMatches.get(input.taskId);
    if (picked) {
      startPomodoro(picked);
      return { ok: true };
    }
    const created = await createPomodoroTask(input.create);
    if (created.ok) startPomodoro(created.task);
    return { ok: created.ok, error: created.error };
  });

  ipcMain.handle('pomodoro:postpone', async (event, taskId) => {
    if (!isPomodoroSender(event) || !clickupReady()) return { ok: false, error: CLICKUP_SETUP_ERROR };
    const task = pomodoroMatches.get(taskId);
    if (!task) return { ok: false, error: 'Pick a task from the list.' };
    const now = new Date();
    try {
      const due = await clickupFor(config).postponeTask(task.id, now);
      pomodoroMatches.set(task.id, { ...task, due });
      return { ok: true, task: clickup.toListItem({ ...task, due }, now) };
    } catch {
      return { ok: false, error: 'Could not move the due date in ClickUp. Try again.' };
    }
  });

  ipcMain.handle('pomodoro:open-task', (event, taskId) => {
    if (!isPomodoroSender(event)) return;
    const url = pomodoroMatches.get(taskId)?.url;
    if (/^https:\/\//.test(url ?? '')) shell.openExternal(url);
  });

  ipcMain.handle('pomodoro:open-link', (event, taskId, url) => {
    if (!isPomodoroSender(event) || typeof url !== 'string' || !/^https?:\/\//.test(url)) return;
    if (pomodoroMatches.get(taskId)?.name?.includes(url)) shell.openExternal(url);
  });

  ipcMain.handle('pomodoro:star', async (event, taskId, starred) => {
    if (!isPomodoroSender(event) || !clickupReady()) return { ok: false, error: CLICKUP_SETUP_ERROR };
    const task = pomodoroMatches.get(taskId);
    if (!task) return { ok: false, error: 'Pick a task from the list.' };
    try {
      const priority = await clickupFor(config).setStarred(task.id, Boolean(starred));
      pomodoroMatches.set(task.id, { ...task, priority });
      return { ok: true, task: clickup.toListItem({ ...task, priority }, new Date()) };
    } catch {
      return { ok: false, error: 'Could not change the priority in ClickUp. Try again.' };
    }
  });

  ipcMain.handle('pomodoro:complete', async (event, taskId) => {
    if (!isPomodoroSender(event) || !clickupReady()) return { ok: false, error: CLICKUP_SETUP_ERROR };
    const task = pomodoroMatches.get(taskId);
    if (!task) return { ok: false, error: 'Pick a task from the list.' };
    try {
      await clickupFor(config).completeTask(task.id);
    } catch (error) {
      return {
        ok: false,
        error:
          error.message === 'no-closing-status'
            ? 'Its list has no closed status.'
            : "Couldn't update ClickUp. Try again.",
      };
    }
    pomodoroMatches.delete(task.id);
    return { ok: true };
  });

  ipcMain.handle('pomodoro:create', async (event, name) => {
    if (!isPomodoroSender(event) || !clickupReady()) return { ok: false, error: CLICKUP_SETUP_ERROR };
    const created = await createPomodoroTask(name);
    return created.ok ? { ok: true, task: clickup.toListItem(created.task, new Date()) } : created;
  });

  ipcMain.handle('settings:whatsapp-link', (event) => {
    if (!isSettingsSender(event) || !settingsEditable()) return { ok: false };
    if (!config.whatsappRecipient) return { ok: false, error: 'Save the WhatsApp number that gets the codes first.' };
    if (['linked', 'qr'].includes(whatsappClient.status)) return { ok: true };
    whatsappClient.connect();
    return { ok: true };
  });

  ipcMain.handle('settings:whatsapp-unlink', async (event, input = {}) => {
    if (!isSettingsSender(event) || !settingsEditable()) return { ok: false };
    if (isConfigured(config)) {
      const rejected = looseningErrors(input, UNLINK_CHANGES);
      if (rejected) {
        return { ok: false, reason: 'verify', changes: UNLINK_CHANGES, whatsapp: whatsappAvailable(), errors: rejected };
      }
      settingsOtp = null;
    }
    await whatsappClient.logout();
    return { ok: true };
  });

  ipcMain.handle('report:status', (event) => (isReportSender(event) ? todayReport() : null));

  ipcMain.handle('settings:get', (event) => {
    if (!isSettingsSender(event)) return null;
    return {
      ...toPublicSettings(config),
      editable: settingsEditable(),
      whatsapp: { status: whatsappClient.status },
      version: app.getVersion(),
    };
  });

  ipcMain.handle('settings:mode-status', (event) => {
    if (!isSettingsSender(event)) return null;
    return {
      canStart: isConfigured(config) && !inSession() && !focusing(),
      focusing: focusing(),
      running: inSession() ? { name: sessionName(), until: state.sessionUntil } : null,
      choices: blocklist.SESSION_CHOICES_MIN,
    };
  });

  ipcMain.handle('settings:start-mode', (event, id, minutes) => ({
    ok: isSettingsSender(event) && blocklist.SESSION_CHOICES_MIN.includes(minutes) && startModeSession(id, minutes),
  }));

  ipcMain.handle('settings:end-mode', (event) => {
    if (isSettingsSender(event) && inSession()) endSession();
  });

  ipcMain.handle('settings:apps', (event) => (isSettingsSender(event) ? blocklist.installedApps(listFolder) : []));

  ipcMain.handle('settings:save', (event, input) => {
    if (!isSettingsSender(event) || !settingsEditable()) {
      return { ok: false, errors: ['Settings are locked during sleep hours.'] };
    }
    const { next, changes, errors } = pendingSettings(input);
    if (errors) return { ok: false, errors };
    if (changes.length) {
      const rejected = looseningErrors(input, changes);
      if (rejected) return { ok: false, reason: 'verify', changes, whatsapp: whatsappAvailable(), errors: rejected };
      settingsOtp = null;
    }
    config = next;
    store.saveConfig(config);
    if (!state.trackingSince) updateState({ trackingSince: Date.now() });
    tick();
    return { ok: true };
  });

  ipcMain.handle('settings:send-otp', async (event, input) => {
    if (!isSettingsSender(event) || !settingsEditable()) return { ok: false, error: 'Settings are locked.' };
    const { changes, errors } = approvalChanges(input);
    if (errors) return { ok: false, error: errors.join(' ') };
    if (!changes.length) return { ok: false, error: 'These changes need no approval.' };
    if (!whatsappAvailable()) return { ok: false, error: 'WhatsApp is not connected.' };
    const now = Date.now();
    const resendMs = otp.resendRemainingMs(settingsOtp?.record, now);
    if (resendMs > 0) return { ok: false, error: 'Code already sent.', resendMs };
    const code = otp.formatOtp(randomInt(10 ** otp.OTP_LENGTH));
    try {
      await whatsappClient.sendText(config.whatsappRecipient, otp.settingsOtpMessage(code, changes));
    } catch {
      return { ok: false, error: 'Could not send the WhatsApp message. Try again.' };
    }
    settingsOtp = {
      record: otp.createOtpRecord(code, randomBytes(16).toString('hex'), now),
      changesKey: JSON.stringify(changes),
    };
    return { ok: true, resendMs: otp.RESEND_COOLDOWN_MS };
  });

  ipcMain.handle('quit:confirm', (event, input) => {
    if (!isQuitSender(event)) return { ok: false, errors: [] };
    if (!settingsEditable()) return { ok: false, errors: ['Quit is disabled during sleep hours.'] };
    const rejected = passcodeErrors(input);
    if (rejected) return { ok: false, errors: rejected };
    quitAllowed = true;
    app.quit();
    return { ok: true };
  });
};

const start = () => {
  app.on('second-instance', openSettings);
  app.on('window-all-closed', () => {});
  app.on('before-quit', (event) => {
    if (systemShuttingDown) {
      // Lock windows refuse to close, which would cancel the shutdown.
      hideLock();
      return;
    }
    if (quitAllowed) return;
    event.preventDefault();
    if (settingsEditable()) openQuit();
  });

  app.whenReady().then(() => {
    app.dock?.hide();
    Menu.setApplicationMenu(
      Menu.buildFromTemplate([
        { role: 'appMenu' },
        { role: 'editMenu' },
        {
          role: 'windowMenu',
          submenu: [{ label: 'Close Window', accelerator: 'CmdOrCtrl+W', click: (_item, win) => win?.close() }],
        },
      ]),
    );
    if (app.isPackaged && process.platform !== 'linux') {
      app.setLoginItemSettings({ openAtLogin: true });
    }

    store = createStore(app.getPath('userData'));
    config = store.loadConfig();
    state = store.loadState();
    history = store.loadHistory();
    pomodoroLog = store.loadPomodoros();
    if (state.pomodoroLog) {
      // Before pomodoros.json, today's pomodoros lived in state.json.
      if (!pomodoroLog.length) store.savePomodoros((pomodoroLog = state.pomodoroLog));
      updateState({ pomodoroLog: undefined });
    }
    if (isConfigured(config) && !state.trackingSince) updateState({ trackingSince: Date.now() });
    if (!state.morningPromptedAt) updateState({ morningPromptedAt: Date.now() });

    whatsappClient = whatsapp.createClient({
      authDir: whatsappAuthDir(),
      onStatus: sendWhatsAppUpdate,
      onQr: async (qr) => {
        whatsappQr = await QRCode.toDataURL(qr, { margin: 1, width: 240 });
        sendWhatsAppUpdate();
      },
    });
    if (whatsappClient.status !== 'unlinked') whatsappClient.connect();

    codesApp = createCodesApp({
      settings: store.loadCodes(),
      save: store.saveCodes,
      preload: PRELOAD,
      renderer: RENDERER,
      settingsWindow: () => settingsWindow,
      cornerBounds,
      onActiveDisplay,
      inMeeting: () => Boolean(meetingState.kind),
      isLocked: () => lockWindows.length > 0,
      onChange: () => {
        updateTray(new Date());
        updateTrayTitle();
        followCursor();
      },
    });

    registerIpc();
    createTray();
    codesApp.start();
    setTimeout(checkForUpdate, appUpdate.FIRST_CHECK_MS);
    setInterval(checkForUpdate, appUpdate.UPDATE_CHECK_MS);
    globalShortcut.register(POMODORO_SHORTCUT, showPomodoro);

    powerMonitor.on('resume', relockAfterWake);
    powerMonitor.on('resume', codesApp.wake);
    powerMonitor.on('unlock-screen', relockAfterWake);
    if (process.platform === 'darwin') {
      systemPreferences.subscribeWorkspaceNotification('NSWorkspaceActiveSpaceDidChangeNotification', bringLockToFront);
      // Catch apps switched to mid-session without waiting for the next tick.
      systemPreferences.subscribeWorkspaceNotification('NSWorkspaceDidActivateApplicationNotification', () => {
        if (inSession()) enforceBlocklist();
      });
    }
    powerMonitor.on('shutdown', () => (systemShuttingDown = true));
    screen.on('display-added', rebuildLock);
    screen.on('display-removed', rebuildLock);

    tick();
    if (pomodoroActive()) showTimer();
    setInterval(tick, TICK_MS);
    setInterval(updateTrayTitle, TITLE_TICK_MS);
    if (!isConfigured(config)) openSettings();
  });
};

if (app.requestSingleInstanceLock()) start();
else app.quit();
