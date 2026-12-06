import { execFileSync } from 'node:child_process';
import { lstatSync, readFileSync, readlinkSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const projectRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const patterns = [
  { name: 'Meta access token', regex: /\bEAA[A-Za-z0-9]{20,}\b/g },
  { name: 'Google API key', regex: /\bAIza[A-Za-z0-9_-]{30,}\b/g },
  { name: 'JWT', regex: /\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b/g },
  { name: 'PostgreSQL credential URL', regex: /\bpostgres(?:ql)?:\/\/[^:\s/@]+:[^@\s/]+@/gi },
  { name: 'Secret key', regex: /\bsk-[A-Za-z0-9_-]{20,}\b/g },
];

export const findSecretMatches = (content) => {
  const matches = [];

  for (const { name, regex } of patterns) {
    const matcher = new RegExp(regex.source, regex.flags);
    let match;
    while ((match = matcher.exec(content)) !== null) {
      const line = content.slice(0, match.index).split(/\r\n|\n|\r/).length;
      matches.push({ name, line });
    }
  }

  return matches.sort((left, right) => left.line - right.line || left.name.localeCompare(right.name));
};

const scanTrackedFiles = () => {
  const trackedFiles = execFileSync('git', ['ls-files', '-z'], { cwd: projectRoot })
    .toString('utf8')
    .split('\0')
    .filter(Boolean);
  const findings = [];
  let scanFailed = false;

  for (const trackedFile of trackedFiles) {
    const filePath = join(projectRoot, ...trackedFile.split('/'));
    try {
      const stat = lstatSync(filePath);
      const content = stat.isSymbolicLink()
        ? readlinkSync(filePath)
        : readFileSync(filePath).toString('latin1');
      for (const match of findSecretMatches(content)) {
        findings.push({ file: trackedFile, ...match });
      }
    } catch (error) {
      if (error.code !== 'ENOENT') {
        console.error(`Unable to scan tracked file: ${trackedFile}`);
        scanFailed = true;
      }
    }
  }

  if (findings.length > 0) {
    console.error('Potential secrets found in tracked files:');
    for (const finding of findings) {
      console.error(`  ${finding.file}:${finding.line} (${finding.name})`);
    }
  } else if (!scanFailed) {
    console.log(`Secret scan passed (${trackedFiles.length} tracked files scanned).`);
  }

  return findings.length > 0 || scanFailed ? 1 : 0;
};

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    process.exitCode = scanTrackedFiles();
  } catch {
    console.error('Secret scan could not enumerate tracked files.');
    process.exitCode = 1;
  }
}
