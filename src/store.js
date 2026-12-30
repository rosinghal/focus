const fs = require('node:fs');
const path = require('node:path');
const { withDefaults } = require('./config');
const { NO_CODES } = require('./code-hub');

const readJson = (file) => {
  try {
    return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch {
    return {};
  }
};

const writeJson = (file, data) => {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, JSON.stringify(data, null, 2), { mode: 0o600 });
};

const createStore = (dir) => {
  const configFile = path.join(dir, 'config.json');
  const stateFile = path.join(dir, 'state.json');
  const historyFile = path.join(dir, 'history.json');
  const pomodorosFile = path.join(dir, 'pomodoros.json');
  const codesFile = path.join(dir, 'codes.json');
  return {
    loadConfig: () => withDefaults(readJson(configFile)),
    saveConfig: (config) => writeJson(configFile, config),
    loadState: () => ({
      bypassUntil: 0,
      graceUsedAt: 0,
      trackingSince: 0,
      sessionUntil: 0,
      sessionMode: '',
      hiddenApps: [],
      pomodoro: null,
      pomodoroSummary: null,
      sessionLog: [],
      morningPromptedAt: 0,
      today: null,
      ...readJson(stateFile),
    }),
    saveState: (state) => writeJson(stateFile, state),
    loadHistory: () => readJson(historyFile).events ?? [],
    saveHistory: (events) => writeJson(historyFile, { events }),
    loadPomodoros: () => readJson(pomodorosFile).entries ?? [],
    savePomodoros: (entries) => writeJson(pomodorosFile, { entries }),
    // Holds keys and mailbox passwords, never codes.
    loadCodes: () => ({ ...NO_CODES, ...readJson(codesFile) }),
    saveCodes: (settings) => writeJson(codesFile, settings),
  };
};

module.exports = { createStore };
