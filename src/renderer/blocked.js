const $ = (id) => document.getElementById(id);
const params = new URLSearchParams(location.search);
const kind = params.get('kind') === 'notice' ? 'notice' : 'offer';
const modeName = params.get('modeName') ?? 'Entertainment';
const choices = (params.get('choices') ?? '25').split(',').map(Number);

const DEFAULT_MINUTES = 25;

const chosen = () => Number(new FormData($('offer')).get('minutes'));

const renderStart = () => ($('start').textContent = `Start ${chosen()} min`);

const choice = (minutes) => {
  const label = document.createElement('label');
  const radio = Object.assign(document.createElement('input'), { type: 'radio', name: 'minutes', value: minutes, checked: minutes === DEFAULT_MINUTES });
  label.append(radio, Object.assign(document.createElement('span'), { textContent: `${minutes} min` }));
  return label;
};

$(kind).classList.remove('hidden');
$('mode').textContent = modeName;
$('name').textContent = params.get('name') ?? 'This';
$('notice-text').textContent = `Only the ${modeName} sites and apps are open until ${params.get('until')}.`;
$('choices').replaceChildren(...choices.map(choice));
renderStart();

if (params.has('todaySessions')) {
  const sessions = Number(params.get('todaySessions'));
  document.querySelectorAll('.stats').forEach((el) => {
    el.textContent = `Today: ${plural(sessions, 'session')}, ${duration(Number(params.get('todayMinutes')))}`;
    el.classList.remove('hidden');
  });
}

document.querySelectorAll('.close').forEach((button) => button.addEventListener('click', () => window.close()));
$('choices').addEventListener('change', renderStart);
$('offer').addEventListener('submit', async (event) => {
  event.preventDefault();
  await window.focusLock.startSession(chosen());
  window.close();
});
document.querySelector(kind === 'offer' ? '#choices :checked' : '#notice .close').focus();
