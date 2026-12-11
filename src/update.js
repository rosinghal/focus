const RELEASES_URL = 'https://api.github.com/repos/rosinghal/focus/releases?per_page=30';
const UPDATE_CHECK_MS = 6 * 60 * 60 * 1000;
const FIRST_CHECK_MS = 30 * 1000;

const parseVersion = (text) => {
  const parts = String(text ?? '').replace(/^v/, '').split('.').map(Number);
  return parts.length === 3 && parts.every((part) => Number.isInteger(part) && part >= 0) ? parts : null;
};

const isNewer = (candidate, current) => {
  const a = parseVersion(candidate);
  const b = parseVersion(current);
  if (!a || !b) return false;
  const i = a.findIndex((part, index) => part !== b[index]);
  return i !== -1 && a[i] > b[i];
};

// Patch releases ship without DMGs, so only releases with a DMG for this chip count as an update.
const dmgName = (arch) => (arch === 'arm64' ? '-arm64.dmg' : '-x64.dmg');

const newestUpdate = (current, releases, arch) => {
  const found = (Array.isArray(releases) ? releases : [])
    .filter((release) => !release.draft && isNewer(release.tag_name, current))
    .map((release) => ({
      version: String(release.tag_name).replace(/^v/, ''),
      page: release.html_url,
      url: (release.assets ?? []).find((asset) => asset.name?.endsWith(dmgName(arch)))?.browser_download_url,
    }))
    .filter((release) => release.url)
    .sort((x, y) => (isNewer(x.version, y.version) ? -1 : 1));
  return found[0] ?? null;
};

const fetchReleases = async () => {
  const response = await fetch(RELEASES_URL, { headers: { Accept: 'application/vnd.github+json', 'User-Agent': 'Focus' } });
  if (!response.ok) throw new Error(`GitHub ${response.status}`);
  return response.json();
};

module.exports = { UPDATE_CHECK_MS, FIRST_CHECK_MS, parseVersion, isNewer, newestUpdate, fetchReleases };
