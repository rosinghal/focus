// Times and lengths read the same in every window, and the same as in the Android app (Usage.kt, Schedule.kt).
const pad = (value) => String(value).padStart(2, '0');

const plural = (count, word) => `${count} ${word}${count === 1 ? '' : 's'}`;

const duration = (minutes) => (minutes < 60 ? `${minutes} min` : `${Math.floor(minutes / 60)} h ${pad(minutes % 60)} min`);

const durationMs = (ms) => duration(Math.round(ms / 60000));

const clock = (ms) => {
  const date = new Date(ms);
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`;
};

const countdown = (ms) => {
  const seconds = Math.max(0, Math.ceil(ms / 1000));
  const minutes = Math.floor(seconds / 60);
  return minutes < 60 ? `${minutes}:${pad(seconds % 60)}` : `${Math.floor(minutes / 60)}:${pad(minutes % 60)}:${pad(seconds % 60)}`;
};
