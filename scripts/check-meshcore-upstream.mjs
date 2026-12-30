// Compares the files the MeshCore client was ported from with their latest version upstream.
//   node scripts/check-meshcore-upstream.mjs            says what changed, as Markdown; nothing when all is the same
//   node scripts/check-meshcore-upstream.mjs --update   remembers the current versions, once a change was looked at (and ported when needed)
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';

const file = new URL('meshcore-upstream.json', import.meta.url);
const known = JSON.parse(readFileSync(file, 'utf8'));
const changed = [];
for (const [path, { sha, port }] of Object.entries(known.files)) {
  const res = await fetch(`https://raw.githubusercontent.com/${known.repo}/HEAD/${path}`);
  if (!res.ok && res.status !== 404) throw new Error(`${path}: HTTP ${res.status}`);
  const bytes = res.ok ? Buffer.from(await res.arrayBuffer()) : null;
  // The same id as git gives the file.
  const now = bytes && createHash('sha1').update(`blob ${bytes.length}\0`).update(bytes).digest('hex');
  if (now === sha) continue;
  changed.push(`- [\`${path}\`](https://github.com/${known.repo}/commits/HEAD/${path}) ${now ? 'changed' : 'is gone'} → \`${port}\``);
  if (now) known.files[path].sha = now;
}
if (process.argv.includes('--update')) {
  writeFileSync(file, JSON.stringify(known, null, 2) + '\n');
  console.error(`${changed.length} updated`);
} else if (changed.length) {
  console.log(`These files of [${known.repo}](https://github.com/${known.repo}) are no longer as they were when Ready's MeshCore client was made from them:\n\n${changed.join('\n')}\n
Look at what changed, port it if it matters (new radio firmware, a new version of the compression), then run \`node scripts/check-meshcore-upstream.mjs --update\` and commit \`scripts/meshcore-upstream.json\`.`);
}
