export const createInMemoryRateLimiter = (limit = 10, windowMs = 60_000, now = Date.now) => {
  const requestsByIp = new Map();

  return {
    check(ip) {
      const currentTime = now();

      for (const [key, requestWindow] of requestsByIp) {
        if (requestWindow.resetAt <= currentTime) requestsByIp.delete(key);
      }

      const requestWindow = requestsByIp.get(ip);
      if (!requestWindow || requestWindow.resetAt <= currentTime) {
        requestsByIp.set(ip, { count: 1, resetAt: currentTime + windowMs });
        return { limited: false, retryAfterSeconds: 0 };
      }

      if (requestWindow.count >= limit) {
        return {
          limited: true,
          retryAfterSeconds: Math.max(1, Math.ceil((requestWindow.resetAt - currentTime) / 1000)),
        };
      }

      requestWindow.count += 1;
      return { limited: false, retryAfterSeconds: 0 };
    },
  };
};

export const getRequestIp = (request) => {
  const forwardedIp = request.headers.get('x-forwarded-for')?.split(',')[0].trim();
  return forwardedIp || request.headers.get('x-real-ip') || 'unknown';
};
