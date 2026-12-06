export const createDoctorAuthMiddleware = (supabase) => async (req, res, next) => {
  const authorization = req.get('authorization') || '';
  const token = authorization.match(/^Bearer\s+(\S+)$/i)?.[1];

  if (!token) {
    return res.status(401).json({ success: false, error: 'Authentication required' });
  }

  try {
    const { data, error: authError } = await supabase.auth.getUser(token);
    if (authError || !data?.user) {
      return res.status(401).json({ success: false, error: 'Invalid authentication token' });
    }

    const { data: doctor, error: doctorError } = await supabase
      .from('doctors')
      .select('id')
      .eq('auth_user_id', data.user.id)
      .maybeSingle();

    if (doctorError) return next(doctorError);
    if (!doctor) {
      return res.status(403).json({ success: false, error: 'Doctor account required' });
    }

    req.doctorId = doctor.id;
    return next();
  } catch (error) {
    return next(error);
  }
};
