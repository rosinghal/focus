const splitEntries = (text) => text.split(/[\n,]/).map((entry) => entry.trim()).filter(Boolean);

// A box of entries with an input to add more. `values()` includes what is typed but not added yet.
const listEditor = ({ values, placeholder, label, suggestionsId }) => {
  let entries = [...values];
  const box = document.createElement('div');
  box.className = 'list';
  const input = Object.assign(document.createElement('input'), { type: 'text', placeholder, spellcheck: false });
  input.setAttribute('aria-label', label);
  if (suggestionsId) input.setAttribute('list', suggestionsId);

  const changed = () => box.dispatchEvent(new Event('input', { bubbles: true }));

  const item = (entry) => {
    const node = document.createElement('span');
    node.className = 'item';
    const text = Object.assign(document.createElement('span'), { textContent: entry, title: entry });
    const remove = Object.assign(document.createElement('button'), { type: 'button', textContent: '×' });
    remove.setAttribute('aria-label', `Remove ${entry}`);
    remove.addEventListener('click', () => {
      entries = entries.filter((other) => other !== entry);
      render();
      input.focus();
      changed();
    });
    node.append(text, remove);
    return node;
  };

  const render = () => {
    box.replaceChildren(...entries.map(item), input);
    input.placeholder = entries.length ? 'Add another' : placeholder;
  };

  const withTyped = () => [...new Set([...entries, ...splitEntries(input.value)])];

  const add = () => {
    if (!input.value.trim()) return;
    const hadFocus = document.activeElement === input;
    entries = withTyped();
    input.value = '';
    render();
    if (hadFocus) input.focus();
    changed();
  };

  input.addEventListener('keydown', (event) => {
    if (event.key === 'Enter' || (event.key === ',' && input.value.trim())) {
      event.preventDefault();
      add();
    } else if (event.key === 'Backspace' && !input.value && entries.length) {
      entries = entries.slice(0, -1);
      render();
      input.focus();
      changed();
    }
  });
  input.addEventListener('paste', (event) => {
    const text = event.clipboardData.getData('text');
    if (!/\n/.test(text)) return;
    event.preventDefault();
    input.value = text.replace(/\n/g, ',');
    add();
  });
  input.addEventListener('change', add);
  box.addEventListener('click', (event) => event.target === box && input.focus());
  render();
  return Object.assign(box, { values: withTyped });
};
