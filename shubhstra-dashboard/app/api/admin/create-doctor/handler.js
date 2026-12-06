import { z } from 'zod';
import { getRequestIp } from './rateLimit.js';

const optionalText = (maxLength) => z.string().trim().max(maxLength).optional().transform((value) => value || null);
const optionalFee = z.preprocess(
  (value) => (value === '' || value === undefined || value === null ? null : Number(value)),
  z.number().finite().nonnegative().nullable(),
);

const doctorInputSchema = z.object({
  email: z.string().trim().email().max(254).transform((email) => email.toLowerCase()),
  password: z.string().min(12).max(128),
  name: z.string().trim().min(1).max(120),
  phone_number: z.string().trim().regex(/^\+[1-9]\d{7,14}$/, 'Phone number must use E.164 format'),
  clinic_name: optionalText(160),
  clinic_address: optionalText(500),
  specialization: optionalText(120),
  consultation_fee: optionalFee,
  welcome_message: z.string().trim().max(500).optional().transform((value) => value || 'Welcome! How can we help you today?'),
  whatsapp_phone_number_id: optionalText(128),
  whatsapp_business_account_id: optionalText(128),
  whatsapp_access_token: optionalText(2048),
});

const jsonResponse = (body, status) => Response.json(body, { status });
const rollbackAuthUser = async (adminClient, userId) => {
  try {
    const { error } = await adminClient.auth.admin.deleteUser(userId);
    return !error;
  } catch {
    return false;
  }
};

const getBearerToken = (request) => {
  const authorization = request.headers.get('authorization') || '';
  return authorization.match(/^Bearer\s+(\S+)$/i)?.[1] || null;
};

export const createDoctorHandler = ({ createSupabaseClient, rateLimiter }) => async (request) => {
  const ip = getRequestIp(request);
  const { limited, retryAfterSeconds } = rateLimiter.check(ip);
  if (limited) {
    return new Response(JSON.stringify({ error: 'Too many requests. Try again later.' }), {
      status: 429,
      headers: {
        'Content-Type': 'application/json',
        'Retry-After': String(retryAfterSeconds),
      },
    });
  }

  const token = getBearerToken(request);
  if (!token) return jsonResponse({ error: 'Authentication required' }, 401);

  const supabaseUrl = process.env.NEXT_PUBLIC_SUPABASE_URL;
  const anonKey = process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY;
  const configuredAdminEmails = process.env.ADMIN_EMAILS;
  if (!supabaseUrl || !anonKey || !configuredAdminEmails?.trim()) {
    return jsonResponse({ error: 'Admin access is not configured' }, 500);
  }

  let authResult;
  try {
    const authClient = createSupabaseClient(supabaseUrl, anonKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });
    authResult = await authClient.auth.getUser(token);
  } catch {
    return jsonResponse({ error: 'Unable to verify authentication' }, 503);
  }

  const user = authResult.data?.user;
  if (authResult.error || !user) return jsonResponse({ error: 'Invalid authentication token' }, 401);

  const adminEmails = new Set(
    configuredAdminEmails.split(',').map((email) => email.trim().toLowerCase()).filter(Boolean),
  );
  if (!user.email || !adminEmails.has(user.email.trim().toLowerCase())) {
    return jsonResponse({ error: 'Administrator access required' }, 403);
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return jsonResponse({ error: 'Request body must be valid JSON' }, 400);
  }

  const parsedInput = doctorInputSchema.safeParse(body);
  if (!parsedInput.success) {
    return jsonResponse({ error: 'Invalid doctor details', details: parsedInput.error.flatten().fieldErrors }, 400);
  }

  const serviceRoleKey = process.env.SUPABASE_SERVICE_ROLE_KEY;
  if (!serviceRoleKey) return jsonResponse({ error: 'Doctor provisioning is not configured' }, 500);

  const input = parsedInput.data;
  let adminClient;
  try {
    adminClient = createSupabaseClient(supabaseUrl, serviceRoleKey, {
      auth: { autoRefreshToken: false, persistSession: false },
    });
  } catch {
    return jsonResponse({ error: 'Doctor provisioning is unavailable' }, 503);
  }

  let authUser;
  try {
    const { data, error } = await adminClient.auth.admin.createUser({
      email: input.email,
      password: input.password,
      email_confirm: true,
      user_metadata: { name: input.name },
    });

    if (error || !data?.user) {
      return jsonResponse({ error: 'Unable to create the doctor account' }, 400);
    }
    authUser = data.user;
  } catch {
    return jsonResponse({ error: 'Unable to create the doctor account' }, 500);
  }

  let doctorData;
  try {
    const { data, error } = await adminClient
      .from('doctors')
      .insert({
        auth_user_id: authUser.id,
        email: input.email,
        name: input.name,
        phone_number: input.phone_number,
        clinic_name: input.clinic_name,
        clinic_address: input.clinic_address,
        specialization: input.specialization,
        consultation_fee: input.consultation_fee,
        welcome_message: input.welcome_message,
        whatsapp_phone_number_id: input.whatsapp_phone_number_id,
        whatsapp_business_account_id: input.whatsapp_business_account_id,
        whatsapp_access_token: input.whatsapp_access_token,
        is_active: true,
      })
      .select()
      .single();

    if (error || !data) {
      if (!await rollbackAuthUser(adminClient, authUser.id)) {
        return jsonResponse({ error: 'Doctor creation failed and account cleanup needs administrator attention' }, 500);
      }
      return jsonResponse({ error: 'Unable to create the doctor record; the auth account was rolled back' }, 500);
    }
    doctorData = data;
  } catch {
    if (!await rollbackAuthUser(adminClient, authUser.id)) {
      return jsonResponse({ error: 'Doctor creation failed and account cleanup needs administrator attention' }, 500);
    }
    return jsonResponse({ error: 'Unable to create the doctor record; the auth account was rolled back' }, 500);
  }

  let clinicConfigWarning;
  try {
    const { error } = await adminClient.from('clinic_config').insert({
      doctor_id: doctorData.id,
      opening_time: '09:00:00',
      closing_time: '18:00:00',
      holidays: [],
    });
    if (error) clinicConfigWarning = 'Doctor created, but default clinic hours were not configured.';
  } catch {
    clinicConfigWarning = 'Doctor created, but default clinic hours were not configured.';
  }

  return jsonResponse({
    success: true,
    message: 'Doctor account created successfully',
    doctor: {
      id: doctorData.id,
      email: doctorData.email,
      name: doctorData.name,
    },
    ...(clinicConfigWarning ? { warning: clinicConfigWarning } : {}),
  }, 200);
};
