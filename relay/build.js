'use strict';

// Packs the relay into the single file that launcher.js installs. Same code, same bytes: an unchanged relay isn't restarted.

const fs = require('node:fs');
const path = require('node:path');

const PARTS = ['index.js', 'package.json', 'lib', 'public'];

const listFiles = (name) => {
  const full = path.join(__dirname, name);
  if (!fs.statSync(full).isDirectory()) return [name];
  return fs.readdirSync(full).sort().flatMap((child) => listFiles(`${name}/${child}`));
};

const pack = () =>
  JSON.stringify({
    files: Object.fromEntries(PARTS.flatMap(listFiles).map((name) => [name, fs.readFileSync(path.join(__dirname, name), 'base64')])),
  });

if (require.main === module) {
  const [, , output] = process.argv;
  fs.mkdirSync(path.dirname(output), { recursive: true });
  fs.writeFileSync(output, pack());
}

module.exports = { pack };
