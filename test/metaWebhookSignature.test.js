import assert from 'node:assert/strict';
import { createHmac } from 'node:crypto';
import test from 'node:test';
import { isValidMetaWebhookSignature } from '../src/middleware/metaWebhookSignature.js';

const appSecret = 'test-meta-app-secret';
const rawBody = Buffer.from('{"object":"whatsapp_business_account"}');
const signatureFor = (body) => `sha256=${createHmac('sha256', appSecret).update(body).digest('hex')}`;

test('accepts a valid signature over the exact raw request body', () => {
  assert.equal(isValidMetaWebhookSignature(rawBody, signatureFor(rawBody), appSecret), true);
});

test('rejects a signature when the request body has changed', () => {
  assert.equal(
    isValidMetaWebhookSignature(Buffer.from(`${rawBody.toString()} `), signatureFor(rawBody), appSecret),
    false,
  );
});

test('rejects missing secrets and malformed signatures', () => {
  assert.equal(isValidMetaWebhookSignature(rawBody, signatureFor(rawBody), ''), false);
  assert.equal(isValidMetaWebhookSignature(rawBody, 'sha256=invalid', appSecret), false);
});
