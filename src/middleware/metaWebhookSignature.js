import { createHmac, timingSafeEqual } from 'node:crypto';

export const isValidMetaWebhookSignature = (rawBody, signature, appSecret) => {
  if (!Buffer.isBuffer(rawBody) || !signature || !appSecret) return false;

  const match = /^sha256=([a-f0-9]{64})$/i.exec(signature);
  if (!match) return false;

  const expected = createHmac('sha256', appSecret).update(rawBody).digest();
  const supplied = Buffer.from(match[1], 'hex');
  return supplied.length === expected.length && timingSafeEqual(supplied, expected);
};

export const verifyMetaWebhookSignature = (req, res, next) => {
  const appSecret = process.env.META_APP_SECRET;
  if (!appSecret) {
    return res.status(503).send('Webhook signature verification is not configured');
  }

  const signature = req.get('x-hub-signature-256');
  if (!isValidMetaWebhookSignature(req.rawBody, signature, appSecret)) {
    return res.status(401).send('Invalid webhook signature');
  }

  return next();
};
