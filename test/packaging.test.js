const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { dependencies } = require('../package.json');

// electron-builder packs only declared dependencies, so a required peer missing here breaks the installed app.
// Baileys needs sharp only for media thumbnails; Focus sends text.
const UNUSED_PEERS = { baileys: ['sharp'] };

// Some packages don't export their package.json, so read the file.
const manifest = (name) =>
  JSON.parse(fs.readFileSync(path.join(__dirname, '../node_modules', name, 'package.json'), 'utf8'));

test('required peer dependencies are declared as dependencies', () => {
  for (const name of Object.keys(dependencies)) {
    const { peerDependencies = {}, peerDependenciesMeta = {} } = manifest(name);
    const required = Object.keys(peerDependencies).filter(
      (peer) => !peerDependenciesMeta[peer]?.optional && !UNUSED_PEERS[name]?.includes(peer),
    );
    for (const peer of required) assert.ok(dependencies[peer], `${name} needs ${peer} in dependencies`);
  }
});
