const { execFileSync } = require('node:child_process');
const { readFileSync } = require('node:fs');
const { resolve } = require('node:path');
const { load } = require('js-yaml');
const { Minimatch } = require('minimatch');

const root = resolve(__dirname, '../..');
const config = readFileSync(resolve(root, '.github/labeler.yml'), 'utf8');
const matcher = glob => new Minimatch(glob, { dot: true, platform: 'linux' });
// Hubs are comments so the labeler skips them. A Windows checkout may end the lines in CRLF.
const hubs = Array.from(config.matchAll(/^# hub: (\S+)[ \t\r]*$/gm), ([, glob]) => matcher(glob));
const areas = Object.entries(load(config))
  .filter(([label]) => label.startsWith('area: '))
  .flatMap(([, rules]) => rules.flatMap(rule => rule['changed-files'] ?? []))
  .flatMap(rule => rule['any-glob-to-any-file'] ?? [])
  .map(matcher);

// Only shipped code has to be covered, not tests or resources. All of solver is, for its
// native code and scripts.
const source = /^([^/]+\/src\/main\/kotlin|solver\/src\/main)\//;

const tracked = execFileSync('git', ['ls-files', '-z'], { cwd: root, encoding: 'utf8' })
  .split('\0')
  .filter(Boolean);
for (const path of tracked) {
  const mapped = areas.some(area => area.match(path));
  const hub = hubs.some(entry => entry.match(path));
  if (mapped && hub) {
    console.error(`${path}: a hub file also matches an area glob in .github/labeler.yml.`);
    process.exitCode = 1;
  } else if (!mapped && !hub && source.test(path)) {
    console.error(`${path}: add an area glob or a hub entry to .github/labeler.yml.`);
    process.exitCode = 1;
  }
}
// A moved or deleted file would leave its entry behind.
for (const entry of hubs) {
  if (!tracked.some(path => entry.match(path))) {
    console.error(`${entry.pattern}: this hub entry in .github/labeler.yml matches no tracked file.`);
    process.exitCode = 1;
  }
}
if (!process.exitCode) {
  const count = tracked.filter(path => source.test(path)).length;
  console.log(`Checked area coverage for ${count} source files.`);
}
