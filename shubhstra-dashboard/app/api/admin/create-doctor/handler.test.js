import assert from 'node:assert/strict';
import test, { after, beforeEach } from 'node:test';
import { createDoctorHandler } from './handler.js';
import { createInMemoryRateLimiter } from './rateLimit.js';

const originalEnvironment = {
  supabaseUrl: process.env.NEXT_PUBLIC_SUPABASE_URL,
  anonKey: process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY,
  serviceRoleKey: process.env.SUPABASE_SERVICE_ROLE_KEY,
  adminEmails: process.env.ADMIN_EMAILS,
};

beforeEach(() => {
  process.env.NEXT_PUBLIC_SUPABASE_URL = 'https://clinic.example.supabase.co';
  process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY = 'anon-key';
  process.env.SUPABASE_SERVICE_ROLE_KEY = 'service-role-key';
  process.env.ADMIN_EMAILS = ' ADMIN@example.com,other@example.com ';
});

after(() => {
  const restore = (name, value) => {
    if (value === undefined) delete process.env[name];
    else process.env[name] = value;
  };

  restore('NEXT_PUBLIC_SUPABASE_URL', originalEnvironment.supabaseUrl);
  restore('NEXT_PUBLIC_SUPABASE_ANON_KEY', originalEnvironment.anonKey);
  restore('SUPABASE_SERVICE_ROLE_KEY', originalEnvironment.serviceRoleKey);
  restore('ADMIN_EMAILS', originalEnvironment.adminEmails);
});

const validPayload = {
  email: ' New.Doctor@example.com ',
  password: 'a-long-password-123',
  name: 'Dr Example',
  phone_number: '+14155552671',
};

const createHarness = ({ user = { id: 'auth-user-id', email: 'admin@example.com' }, doctorError = null } = {}) => {
  const calls = { createUser: [], deleteUser: [], doctorInsert: null };
  const authClient = {
    auth: {
      getUser: async (token) => ({
        data: { user },
        error: token === 'valid-token' ? null : new Error('Invalid token'),
      }),
    },
  };
  const adminClient = {
    auth: {
      admin: {
        createUser: async (input) => {
          calls.createUser.push(input);
          return { data: { user: { id: 'created-auth-user-id' } }, error: null };
        },
        deleteUser: async (id) => {
          calls.deleteUser.push(id);
          return { error: null };
        },
      },
    },
    from: (table) => ({
      insert: (input) => {
        if (table === 'doctors') {
          calls.doctorInsert = input;
          return {
            select: () => ({
              single: async () => ({
                data: doctorError ? null : { id: 'doctor-id', email: input.email, name: input.name },
                error: doctorError,
              }),
            }),
          };
        }
        return { error: null };
      },
    }),
  };

  const handler = createDoctorHandler({
    createSupabaseClient: (_url, key) => (key === 'anon-key' ? authClient : adminClient),
    rateLimiter: createInMemoryRateLimiter(),
  });

  return { handler, calls };
};

const createRequest = ({ token, payload = validPayload, ip = '192.0.2.1' } = {}) => new Request(
  'https://dashboard.example/api/admin/create-doctor',
  {
    method: 'POST',
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      'Content-Type': 'application/json',
      'x-forwarded-for': ip,
    },
    body: JSON.stringify(payload),
  },
);

test('returns 401 when the authorization token is missing', async () => {
  const { handler } = createHarness();

  const response = await handler(createRequest());

  assert.equal(response.status, 401);
});

test('returns 403 when the authenticated user is not in ADMIN_EMAILS', async () => {
  const { handler } = createHarness({ user: { id: 'user-id', email: 'doctor@example.com' } });

  const response = await handler(createRequest({ token: 'valid-token' }));

  assert.equal(response.status, 403);
});

test('creates a doctor for an allowlisted admin and links the auth user', async () => {
  const { handler, calls } = createHarness();

  const response = await handler(createRequest({ token: 'valid-token' }));
  const body = await response.json();

  assert.equal(response.status, 200);
  assert.equal(body.success, true);
  assert.equal(calls.createUser[0].email, 'new.doctor@example.com');
  assert.equal(calls.doctorInsert.auth_user_id, 'created-auth-user-id');
  assert.equal(calls.doctorInsert.phone_number, '+14155552671');
});

test('rejects invalid email, short password, and non-E.164 phone numbers', async () => {
  const { handler, calls } = createHarness();

  const response = await handler(createRequest({
    token: 'valid-token',
    payload: { ...validPayload, email: 'bad-email', password: 'short', phone_number: '4155552671' },
  }));

  assert.equal(response.status, 400);
  assert.equal(calls.createUser.length, 0);
});

test('rolls back the auth user if the doctor record cannot be inserted', async () => {
  const { handler, calls } = createHarness({ doctorError: new Error('insert failed') });

  const response = await handler(createRequest({ token: 'valid-token' }));

  assert.equal(response.status, 500);
  assert.deepEqual(calls.deleteUser, ['created-auth-user-id']);
});

test('limits requests per IP during the configured window', () => {
  let now = 1000;
  const limiter = createInMemoryRateLimiter(2, 1000, () => now);

  assert.equal(limiter.check('192.0.2.1').limited, false);
  assert.equal(limiter.check('192.0.2.1').limited, false);
  assert.equal(limiter.check('192.0.2.1').limited, true);
  now += 1000;
  assert.equal(limiter.check('192.0.2.1').limited, false);
});
