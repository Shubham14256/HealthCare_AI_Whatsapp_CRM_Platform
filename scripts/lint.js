import { readdirSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const projectRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const sourceRoots = ['src', 'test'];

const collectJavaScriptFiles = (directory) => {
  let entries;
  try {
    entries = readdirSync(directory, { withFileTypes: true });
  } catch (error) {
    if (error.code === 'ENOENT') return [];
    throw error;
  }

  return entries.flatMap((entry) => {
    const path = join(directory, entry.name);
    if (entry.isDirectory()) return collectJavaScriptFiles(path);
    return entry.isFile() && entry.name.endsWith('.js') ? [path] : [];
  });
};

const files = sourceRoots.flatMap((root) => collectJavaScriptFiles(join(projectRoot, root)));
if (files.length === 0) {
  console.error('No JavaScript source files found to lint.');
  process.exitCode = 1;
} else {
  let failed = false;
  for (const file of files) {
    const result = spawnSync(process.execPath, ['--check', file], { stdio: 'inherit' });
    if (result.error) throw result.error;
    if (result.status !== 0) failed = true;
  }
  if (failed) process.exitCode = 1;
  else console.log(`Syntax check passed for ${files.length} JavaScript files.`);
}
