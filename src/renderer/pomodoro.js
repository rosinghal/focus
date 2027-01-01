const $ = (id) => document.getElementById(id);

const NEW_TASK = 'new';
const GOAL_ONLY = 'goal';
const SEARCH_DELAY_MS = 400;
const MIN_GOAL_LENGTH = 3;

// Mirrors parseTaskTitle in clickup.js, which the sandboxed renderer can't load.
const HASHTAG = /(^|\s)#([\p{L}\p{N}_-]+)/gu;

let clickup = { clickupReady: false, canCreate: false };
let goal = '';
let searchTimer = null;
let searchId = 0;
let pendingSearch = null;
let shownTasks = [];
let tagFilter = null;

const goalName = () => goal.replace(HASHTAG, ' ').replace(/\s+/g, ' ').trim();
const goalTags = () => [...new Set([...goal.matchAll(HASHTAG)].map((match) => match[2].toLowerCase()))];
const hasGoal = () => goalName().length >= MIN_GOAL_LENGTH;

const span = (className, textContent) => Object.assign(document.createElement('span'), { className, textContent });

const iconButton = (className, textContent, title, onClick) => {
  const button = Object.assign(document.createElement('button'), { type: 'button', className, textContent, title });
  button.setAttribute('aria-label', title);
  button.addEventListener('click', () => onClick(button));
  return button;
};

const due = (task) => {
  const label = span(task.overdue ? 'due overdue' : 'due', task.dueLabel);
  if (task.postponable) label.append(iconButton('postpone', '+1', 'Move to tomorrow', (button) => postpone(button, task)));
  return label;
};

const details = (task) => {
  const small = document.createElement('small');
  const parts = [
    ...(task.dueLabel ? [due(task)] : []),
    ...[task.list, task.status].filter(Boolean).map((text) => span('muted nowrap', text)),
  ];
  parts.forEach((part, index) => small.append(...(index ? [span('muted', ' · '), part] : [part])));
  small.append(...(task.tags ?? []).map((tag) => span('tag', `#${tag}`)));
  return small;
};

const option = (value, title, detail, checked, actions, link, onOpenLink) => {
  const label = document.createElement('label');
  label.className = 'task';
  const radio = Object.assign(document.createElement('input'), { type: 'radio', name: 'task', value, checked });
  const text = document.createElement('span');
  const strong = document.createElement('strong');
  strong.append(...titleNodes(title, onOpenLink));
  if (link) strong.append(link);
  text.append(strong, detail);
  label.append(radio, text, ...actions);
  return label;
};

const NO_PRIORITY = 5;
const byPriority = (a, b) => (a.priority ?? NO_PRIORITY) - (b.priority ?? NO_PRIORITY);

const starButton = (task) => {
  const button = Object.assign(document.createElement('button'), {
    type: 'button',
    className: task.starred ? 'star starred' : 'star',
    textContent: task.starred ? '★\uFE0E' : '☆\uFE0E',
    title: task.starred ? 'Remove star (high priority)' : 'Star (high priority)',
  });
  button.setAttribute('aria-label', button.title);
  button.setAttribute('aria-pressed', String(task.starred));
  button.addEventListener('click', () => toggleStar(button, task));
  return button;
};

const completeButton = (task) =>
  iconButton('complete', '✓\uFE0E', 'Mark done in ClickUp', (button) => complete(button, task));

const openButton = (task) =>
  iconButton('open', '↗', 'Open in ClickUp', () => window.focusLock.openPomodoroTask(task.id));

const createButton = () => {
  const button = Object.assign(document.createElement('button'), { type: 'button', className: 'create', textContent: 'Create' });
  button.setAttribute('aria-label', `Create task “${goalName()}” without starting`);
  button.addEventListener('click', createOnly);
  return button;
};

const searchStatus = (tasks) => {
  if (!hasGoal()) return tasks.length ? 'Due today and overdue' : 'Nothing due today. Write a goal to find or create a task.';
  return tasks.length ? 'Matching tasks assigned to you' : 'No matching tasks.';
};

const selected = () => new FormData($('goal-form')).get('task');

const updateStartLabel = () => {
  $('start').textContent = selected() === NEW_TASK ? 'Create and start' : 'Start';
};

const sameName = (task) => task.name.trim().toLowerCase() === goalName().toLowerCase();

const newTaskDetail = () => {
  const small = document.createElement('small');
  small.append(
    span('muted', clickup.canCreate ? 'New task, due today' : 'Just for this pomodoro, not added to ClickUp'),
    ...(clickup.canCreate ? goalTags().map((tag) => span('tag', `#${tag}`)) : []),
  );
  return small;
};

const shownTags = () => [...new Set(shownTasks.flatMap((task) => task.tags ?? []))].sort();

const renderTagFilter = () => {
  const tags = shownTags();
  if (!tags.includes(tagFilter)) tagFilter = null;
  $('tag-filter').classList.toggle('hidden', !tags.length);
  $('tag-filter').replaceChildren(
    ...tags.map((tag) => {
      const button = Object.assign(document.createElement('button'), {
        type: 'button',
        className: tag === tagFilter ? 'chip active' : 'chip',
        textContent: `#${tag}`,
        title: tag === tagFilter ? 'Show all tasks' : `Show only #${tag}`,
      });
      button.setAttribute('aria-pressed', String(tag === tagFilter));
      button.addEventListener('click', () => {
        tagFilter = tag === tagFilter ? null : tag;
        renderTasks(shownTasks);
      });
      return button;
    }),
  );
};

const typedValue = () => (clickup.canCreate ? NEW_TASK : GOAL_ONLY);

const renderTasks = (allTasks, preferred = selected()) => {
  renderTagFilter();
  const tasks = tagFilter ? allTasks.filter((task) => task.tags?.includes(tagFilter)) : allTasks;
  const offerNew = hasGoal() && !tasks.some(sameName);
  const fallback = tasks[0]?.id ?? (offerNew ? typedValue() : null);
  const keep = tasks.some((task) => task.id === preferred) || (offerNew && preferred === typedValue()) ? preferred : fallback;
  $('tasks').replaceChildren(
    ...(offerNew ? [option(typedValue(), `“${goalName()}”`, newTaskDetail(), keep === typedValue(), clickup.canCreate ? [createButton()] : [])] : []),
    ...tasks.map((task) =>
      option(
        task.id,
        task.name,
        details(task),
        task.id === keep,
        [completeButton(task), starButton(task)],
        openButton(task),
        (url) => window.focusLock.openPomodoroLink(task.id, url),
      ),
    ),
  );
  updateStartLabel();
};

const showTasks = (tasks) => {
  shownTasks = tasks;
  // The new-task tile was only selected because it stood alone while searching.
  renderTasks(tasks, null);
  $('search-status').textContent = searchStatus(tasks);
};

const runSearch = async (id, fresh) => {
  const result = await window.focusLock.searchTasks(hasGoal() ? goalName() : '', fresh);
  if (id !== searchId) return;
  pendingSearch = null;
  $('refresh').disabled = false;
  $('error').textContent = result.ok ? '' : result.error;
  if (result.ok) showTasks(result.tasks);
  else $('search-status').textContent = '';
};

const search = (fresh = false) => {
  clearTimeout(searchTimer);
  searchTimer = null;
  $('search-status').textContent = hasGoal() ? 'Searching…' : 'Loading tasks due today…';
  $('refresh').disabled = true;
  pendingSearch = runSearch(++searchId, fresh);
  return pendingSearch;
};

const onGoalInput = () => {
  const wasGoal = hasGoal();
  goal = $('goal').value.trim();
  $('error').textContent = '';
  if (!wasGoal && !hasGoal()) return;
  clearTimeout(searchTimer);
  searchId++;
  pendingSearch = null;
  shownTasks = [];
  renderTasks([]);
  $('search-status').textContent = hasGoal() ? 'Searching…' : 'Loading tasks due today…';
  searchTimer = setTimeout(search, SEARCH_DELAY_MS);
};

const createOnly = async (event) => {
  const button = event.currentTarget;
  button.disabled = true;
  $('error').textContent = '';
  const result = await window.focusLock.createTask(goal);
  button.disabled = false;
  if (!result.ok) {
    $('error').textContent = result.error;
    return;
  }
  // A search still in flight would replace the list without the new task.
  clearTimeout(searchTimer);
  searchTimer = null;
  searchId++;
  pendingSearch = null;
  shownTasks = [result.task, ...shownTasks];
  renderTasks(shownTasks, result.task.id);
  $('search-status').textContent = 'Task created in ClickUp';
};

const toggleStar = async (button, task) => {
  button.disabled = true;
  $('error').textContent = '';
  const result = await window.focusLock.starTask(task.id, !task.starred);
  button.disabled = false;
  if (!result.ok) {
    $('error').textContent = result.error;
    return;
  }
  shownTasks = shownTasks.map((shown) => (shown.id === result.task.id ? result.task : shown)).sort(byPriority);
  renderTasks(shownTasks);
};

const complete = async (button, task) => {
  button.disabled = true;
  $('error').textContent = '';
  const result = await window.focusLock.completePomodoroTask(task.id);
  button.disabled = false;
  if (!result.ok) {
    $('error').textContent = result.error;
    return;
  }
  shownTasks = shownTasks.filter((shown) => shown.id !== task.id);
  renderTasks(shownTasks);
  $('search-status').textContent = 'Task completed in ClickUp';
};

const postpone = async (button, task) => {
  button.disabled = true;
  $('error').textContent = '';
  const result = await window.focusLock.postponeTask(task.id);
  button.disabled = false;
  if (!result.ok) {
    $('error').textContent = result.error;
    return;
  }
  // The due list only holds tasks due by today, so a postponed one leaves it.
  shownTasks = hasGoal()
    ? shownTasks.map((shown) => (shown.id === result.task.id ? result.task : shown))
    : shownTasks.filter((shown) => shown.id !== result.task.id);
  renderTasks(shownTasks);
  if (!hasGoal()) $('search-status').textContent = searchStatus(shownTasks);
};

const START_WITH = { [NEW_TASK]: 'create', [GOAL_ONLY]: 'goal' };

const start = async () => {
  // Enter before results arrive shows them first rather than starting on a task you haven't seen.
  if (searchTimer || pendingSearch) {
    await (searchTimer ? search() : pendingSearch);
    return;
  }
  const value = clickup.clickupReady ? selected() : hasGoal() && GOAL_ONLY;
  if (!value) {
    $('error').textContent = clickup.clickupReady ? 'Write a goal or pick a task.' : 'Write what you will work on first.';
    return;
  }
  $('start').disabled = true;
  const result = await window.focusLock.startPomodoro({ [START_WITH[value] ?? 'taskId']: START_WITH[value] ? goal : value });
  $('start').disabled = false;
  if (!result.ok) $('error').textContent = result.error;
};

const moveSelection = (event) => {
  const radios = [...document.querySelectorAll('#tasks input[type=radio]')];
  if (!radios.length) return;
  event.preventDefault();
  const step = event.key === 'ArrowDown' ? 1 : -1;
  const index = radios.findIndex((radio) => radio.checked);
  const next = radios[(index + step + radios.length) % radios.length];
  next.checked = true;
  next.scrollIntoView({ block: 'nearest' });
  updateStartLabel();
};

const init = async () => {
  clickup = (await window.focusLock.pomodoroStatus()) ?? clickup;
  document.querySelectorAll('.close').forEach((button) => button.addEventListener('click', () => window.close()));
  $('goal-form').addEventListener('submit', (event) => {
    event.preventDefault();
    start();
  });
  if (!clickup.clickupReady) {
    $('goal').addEventListener('input', () => {
      goal = $('goal').value;
      $('error').textContent = '';
    });
    $('goal').placeholder = 'Write the report';
    $('search-status').textContent = 'Connect ClickUp in Settings › Pomodoro to pick from your tasks.';
    $('search-row').classList.remove('hidden');
    $('refresh').classList.add('hidden');
    return;
  }
  $('goal').placeholder = 'Search, or add a task with #tags';
  $('search-row').classList.remove('hidden');
  $('goal').addEventListener('input', onGoalInput);
  $('goal').addEventListener('keydown', (event) => {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') moveSelection(event);
  });
  $('tasks').addEventListener('change', updateStartLabel);
  $('tasks').setAttribute('role', 'radiogroup');
  $('tasks').setAttribute('aria-label', 'Tasks');
  $('refresh').addEventListener('click', () => search(true));
  search();
};

init();
