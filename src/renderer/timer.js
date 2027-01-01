const $ = (id) => document.getElementById(id);

let view = null;

const showTime = () => {
  if (view?.until) $('time').textContent = countdown(view.until - Date.now());
};

const render = (next) => {
  view = next;
  if (!view) return;
  $('mode').textContent = view.mode;
  $('time').classList.toggle('hidden', !view.until);
  showTime();
  $('task').replaceChildren(...titleNodes(view.task?.name ?? ''));
  $('task').classList.toggle('plain', !view.task?.inClickUp);
  $('break').classList.toggle('hidden', view.mode !== 'Break');
  const { summary } = view;
  $('summary').classList.toggle('hidden', !summary);
  if (!summary) return;
  $('summary-focus').textContent = `Focused ${durationMs(summary.focusedMs)} · ${clock(summary.startedAt)} – ${clock(summary.endedAt)}`;
  const { review } = summary;
  $('review').classList.toggle('hidden', !review);
  if (review) $('review').textContent = `Focus ${review.level} of 10. ${review.note}`;
  $('summary-today').textContent =
    `Today: ${plural(summary.today.count, 'pomodoro')} · ${durationMs(summary.today.focusedMs)} focused`;
  $('task-done').classList.toggle('hidden', !summary.taskCompleted);
  $('complete-row').classList.toggle('hidden', summary.taskCompleted || !view.task?.inClickUp);
};

$('close').addEventListener('click', () => window.close());
$('task').addEventListener('click', (event) => {
  event.preventDefault();
  window.focusLock.openTimerTask();
});
$('complete').addEventListener('click', async () => {
  $('complete').disabled = true;
  $('complete').textContent = 'Completing…';
  $('complete-error').textContent = '';
  const result = await window.focusLock.completeTimerTask();
  $('complete').disabled = false;
  $('complete').textContent = 'Mark task complete';
  if (!result.ok) $('complete-error').textContent = result.error;
});
new ResizeObserver(([entry]) => window.focusLock.resizeTimer(entry.target.getBoundingClientRect().height)).observe(
  document.querySelector('.timer'),
);
window.focusLock.onTimerUpdate(render);
window.focusLock.timerStatus().then(render);
setInterval(showTime, 1000);
