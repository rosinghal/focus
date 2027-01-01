const $ = (id) => document.getElementById(id);

const REFRESH_MS = 5000;

const row = ({ name, minutes, detail }) => {
  const item = document.createElement('li');
  item.classList.toggle('empty', !minutes);
  const label = document.createElement('span');
  label.textContent = name;
  if (detail && minutes) label.append(Object.assign(document.createElement('small'), { className: 'muted', textContent: detail }));
  const value = document.createElement('strong');
  value.textContent = duration(minutes);
  item.append(label, value);
  return item;
};

const rows = ({ pomodoro, entertainment, meeting, modes, unlockedMinutes, noModeMinutes }) => [
  {
    name: 'Pomodoro focus',
    minutes: pomodoro.focusMinutes,
    detail: [
      plural(pomodoro.completed, 'pomodoro'),
      pomodoro.stopped ? `${pomodoro.stopped} stopped` : null,
      pomodoro.averageReview === null ? null : `focus ${pomodoro.averageReview} of 10`,
    ]
      .filter(Boolean)
      .join(' · '),
  },
  { name: 'Breaks', minutes: pomodoro.breakMinutes },
  { name: 'Meetings', minutes: meeting.minutes, detail: plural(meeting.count, 'meeting') },
  { name: 'Entertainment', minutes: entertainment.minutes, detail: plural(entertainment.sessions, 'session') },
  ...modes.map((mode) => ({ name: mode.name, minutes: mode.minutes })),
  { name: 'Unlocked in sleep hours', minutes: unlockedMinutes },
  { name: 'No mode', minutes: noModeMinutes, detail: 'Active, with nothing running' },
];

const render = (report) => {
  if (!report) return;
  $('date').textContent = new Date(report.date).toLocaleDateString([], { weekday: 'long', day: 'numeric', month: 'long' });
  $('active').textContent = duration(report.activeMinutes);
  $('rows').replaceChildren(...rows(report).map(row));
  renderNights(report);
  const { tasks } = report.pomodoro;
  $('tasks-section').classList.toggle('hidden', !tasks.length);
  $('tasks').replaceChildren(
    ...tasks.map((name) => {
      const item = document.createElement('li');
      item.append(...titleNodes(name));
      return item;
    }),
  );
};

const renderNights = ({ week }) => {
  $('night-stats').textContent = nightStats(week) || 'Nights appear here after your first sleep hours with Focus on.';
  $('nights').classList.toggle('hidden', !week.trackedNights);
  $('nights').replaceChildren(...week.nights.map(nightColumn));
};

const refresh = () => window.focusLock.todayReport().then(render);
refresh();
setInterval(refresh, REFRESH_MS);
