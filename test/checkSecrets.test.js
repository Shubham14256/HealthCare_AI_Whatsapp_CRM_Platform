import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { findSecretMatches } from '../scripts/check-secrets.js';

test('detects supported token-like formats without printing their values', () => {
  const examples = [
    `EAA${'m'.repeat(24)}`,
    `AIza${'g'.repeat(32)}`,
    `eyJ${'h'.repeat(12)}.${'p'.repeat(12)}.${'s'.repeat(12)}`,
    ['postgres://', 'user', ':', 'password', '@', 'localhost/database'].join(''),
    `sk-${'k'.repeat(24)}`,
  ];

  const matches = findSecretMatches(examples.join('\n'));

  assert.deepEqual(matches.map(({ name, line }) => [name, line]), [
    ['Meta access token', 1],
    ['Google API key', 2],
    ['JWT', 3],
    ['PostgreSQL credential URL', 4],
    ['Secret key', 5],
  ]);
});

test('ignores placeholders and incomplete token-like strings', () => {
  assert.deepEqual(
    findSecretMatches('EAA... AIza... eyJ...xxx.xxx postgresql://localhost sk-example'),
    [],
  );
});

test('does not match the scanner source against its own patterns', () => {
  const scannerSource = readFileSync(new URL('../scripts/check-secrets.js', import.meta.url), 'utf8');

  assert.deepEqual(findSecretMatches(scannerSource), []);
});
