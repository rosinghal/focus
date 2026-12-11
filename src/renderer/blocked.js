const params = new URLSearchParams(location.search);
const kind = ['offer', 'notice'].includes(params.get('kind')) ? params.get('kind') : 'offer';
const minutes = params.get('minutes') ?? '';
const modeName = params.get('modeName') ?? 'Entertainment mode';

document.getElementById(kind).classList.remove('hidden');
document.querySelectorAll('.name').forEach((el) => (el.textContent = params.get('name') ?? 'This'));
document.getElementById('offer-text').textContent =
  `Start ${minutes} minutes of ${modeName}? Only its sites and apps will work until it ends, and other apps are hidden.`;
document.getElementById('start').textContent = `Start ${modeName}`;
document.getElementById('notice-title').textContent = modeName;
document.getElementById('notice-text').textContent = `Only its sites and apps for ${minutes} more min.`;

if (params.has('todaySessions')) {
  const sessions = Number(params.get('todaySessions'));
  const plural = sessions === 1 ? 'session' : 'sessions';
  document.querySelectorAll('.stats').forEach((el) => {
    el.textContent = `Today: ${sessions} ${plural}, ${params.get('todayMinutes')} min`;
    el.classList.remove('hidden');
  });
}

document.getElementById('not-now').addEventListener('click', () => window.close());
document.querySelectorAll('.close').forEach((button) => button.addEventListener('click', () => window.close()));
document.getElementById('start').addEventListener('click', async () => {
  await window.focusLock.startSession();
  window.close();
});
