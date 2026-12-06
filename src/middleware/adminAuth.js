export const createAdminAuthMiddleware = (supabase, configuredAdminEmails = process.env.ADMIN_EMAILS) => {
  const adminEmails = new Set(
    (configuredAdminEmails || '')
      .split(',')
      .map((email) => email.trim().toLowerCase())
      .filter(Boolean),
  );

  return async (req, res, next) => {
    const authorization = req.get('authorization') || '';
    const token = authorization.match(/^Bearer\s+(\S+)$/i)?.[1];

    if (!token) {
      return res.status(401).json({ error: 'Authentication required' });
    }

    if (adminEmails.size === 0) {
      return res.status(500).json({ error: 'Admin access is not configured' });
    }

    try {
      const { data, error } = await supabase.auth.getUser(token);
      if (error || !data?.user) {
        return res.status(401).json({ error: 'Invalid authentication token' });
      }

      const email = data.user.email?.trim().toLowerCase();
      if (!email || !adminEmails.has(email)) {
        return res.status(403).json({ error: 'Administrator access required' });
      }

      req.adminUser = data.user;
      return next();
    } catch (error) {
      return next(error);
    }
  };
};
