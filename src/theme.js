// The same palette as android/.../Theme.kt and renderer/styles.css, for the moment before a page has loaded.
const BACKGROUND = { light: '#f4f5fa', dark: '#0b0f19' };

const windowBackground = (dark) => (dark ? BACKGROUND.dark : BACKGROUND.light);

module.exports = { BACKGROUND, windowBackground };
