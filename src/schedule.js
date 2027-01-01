const TIME_PATTERN = /^([01]\d|2[0-3]):([0-5]\d)$/;

const isValidTime = (hhmm) => typeof hhmm === 'string' && TIME_PATTERN.test(hhmm);

const toMinutes = (hhmm) => {
  const [hours, minutes] = hhmm.split(':').map(Number);
  return hours * 60 + minutes;
};

const minutesOfDay = (date) => date.getHours() * 60 + date.getMinutes();

const isMinuteInBlockWindow = (now, { start, end }) => {
  const from = toMinutes(start);
  const to = toMinutes(end);
  if (from === to) return false;
  return from < to ? now >= from && now < to : now >= from || now < to;
};

const isInBlockWindow = (date, schedule) => isMinuteInBlockWindow(minutesOfDay(date), schedule);

const MINUTES_PER_DAY = 24 * 60;

const scheduleLoosened = (before, after) =>
  Array.from({ length: MINUTES_PER_DAY }, (_, minute) => minute).some(
    (minute) => isMinuteInBlockWindow(minute, before) && !isMinuteInBlockWindow(minute, after),
  );

const isBypassActive = (nowMs, bypassUntil) => Boolean(bypassUntil) && nowMs < bypassUntil;

const shouldLock = ({ now, schedule, bypassUntil }) =>
  isInBlockWindow(now, schedule) && !isBypassActive(now.getTime(), bypassUntil);

const blockPeriodStart = (date, schedule) => {
  if (!isInBlockWindow(date, schedule)) return null;
  const [hours, minutes] = schedule.start.split(':').map(Number);
  const start = new Date(date.getFullYear(), date.getMonth(), date.getDate(), hours, minutes);
  if (start > date) start.setDate(start.getDate() - 1);
  return start.getTime();
};

// Only a mode already running when sleep hours began holds the lock off, so starting one later can't extend an unlock.
const lockHeldUntil = ({ now, schedule, startedAt, sessionUntil }) => {
  const periodStart = blockPeriodStart(now, schedule);
  const held = periodStart !== null && startedAt > 0 && startedAt < periodStart && sessionUntil > now.getTime();
  return held ? sessionUntil : 0;
};

const nextLockAt = ({ now, schedule, sessionUntil }) => {
  const [hours, minutes] = schedule.start.split(':').map(Number);
  const start = new Date(now.getFullYear(), now.getMonth(), now.getDate(), hours, minutes);
  if (start <= now) start.setDate(start.getDate() + 1);
  return Math.max(start.getTime(), sessionUntil);
};

const lastBlockEnd = (date, schedule) => {
  if (schedule.start === schedule.end) return null;
  const [hours, minutes] = schedule.end.split(':').map(Number);
  const end = new Date(date.getFullYear(), date.getMonth(), date.getDate(), hours, minutes);
  if (end > date) end.setDate(end.getDate() - 1);
  return end.getTime();
};

const ACTIVE_IDLE_SECONDS = 30;

// The first time the user is active after sleep hours end, once per morning.
const isMorningPromptDue = ({ now, schedule, promptedAt, idleSeconds }) => {
  const end = lastBlockEnd(now, schedule);
  return end !== null && !isInBlockWindow(now, schedule) && promptedAt < end && idleSeconds < ACTIVE_IDLE_SECONDS;
};

// Like Screen Time, "One More Minute" can be used once per focus period.
const isGraceAvailable = ({ now, schedule, graceUsedAt }) => {
  const periodStart = blockPeriodStart(now, schedule);
  return periodStart !== null && !(graceUsedAt >= periodStart);
};

const countdownEnd = ({ now, schedule, bypassUntil, sessionUntil, pomodoroUntil = 0 }) => {
  const ends = [];
  if (shouldLock({ now, schedule, bypassUntil: 0 }) && isBypassActive(now.getTime(), bypassUntil)) ends.push(bypassUntil);
  if (sessionUntil > now.getTime()) ends.push(sessionUntil);
  if (pomodoroUntil > now.getTime()) ends.push(pomodoroUntil);
  return ends.length ? Math.min(...ends) : null;
};

const formatCountdown = (ms) => {
  const seconds = Math.max(0, Math.ceil(ms / 1000));
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
};

const clockTime = (ms) => {
  const date = new Date(ms);
  return [date.getHours(), date.getMinutes()].map((part) => String(part).padStart(2, '0')).join(':');
};

module.exports = {
  isValidTime,
  toMinutes,
  isInBlockWindow,
  scheduleLoosened,
  isBypassActive,
  shouldLock,
  blockPeriodStart,
  lockHeldUntil,
  nextLockAt,
  isGraceAvailable,
  lastBlockEnd,
  isMorningPromptDue,
  clockTime,
  countdownEnd,
  formatCountdown,
  ACTIVE_IDLE_SECONDS,
};
