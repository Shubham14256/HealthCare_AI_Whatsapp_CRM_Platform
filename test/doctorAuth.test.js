import assert from 'node:assert/strict';
import test from 'node:test';
import { createDoctorAuthMiddleware } from '../src/middleware/doctorAuth.js';

const createResponse = () => ({
  statusCode: 200,
  body: null,
  status(statusCode) {
    this.statusCode = statusCode;
    return this;
  },
  json(body) {
    this.body = body;
    return this;
  },
});

const invokeMiddleware = async (supabase, authorization = '') => {
  const req = {
    doctorId: undefined,
    get: (name) => (name === 'authorization' ? authorization : undefined),
  };
  const res = createResponse();
  let nextCalled = false;
  let nextError;

  await createDoctorAuthMiddleware(supabase)(req, res, (error) => {
    nextCalled = true;
    nextError = error;
  });

  return { req, res, nextCalled, nextError };
};

test('returns 401 when the authorization header is missing', async () => {
  const supabase = {
    auth: {
      getUser: () => {
        throw new Error('Should not verify a missing token');
      },
    },
  };

  const { res, nextCalled } = await invokeMiddleware(supabase);

  assert.equal(res.statusCode, 401);
  assert.equal(nextCalled, false);
});

test('returns 401 when Supabase rejects the access token', async () => {
  const supabase = {
    auth: {
      getUser: async () => ({ data: { user: null }, error: new Error('Invalid token') }),
    },
  };

  const { res, nextCalled } = await invokeMiddleware(supabase, 'Bearer invalid-token');

  assert.equal(res.statusCode, 401);
  assert.equal(nextCalled, false);
});

test('returns 403 when the verified user has no doctor record', async () => {
  const supabase = {
    auth: {
      getUser: async (token) => {
        assert.equal(token, 'valid-token');
        return { data: { user: { id: 'auth-user-id' } }, error: null };
      },
    },
    from: (table) => ({
      select: (columns) => ({
        eq: (column, value) => {
          assert.equal(table, 'doctors');
          assert.equal(columns, 'id');
          assert.equal(column, 'auth_user_id');
          assert.equal(value, 'auth-user-id');
          return {
            maybeSingle: async () => ({ data: null, error: null }),
          };
        },
      }),
    }),
  };

  const { res, nextCalled } = await invokeMiddleware(supabase, 'Bearer valid-token');

  assert.equal(res.statusCode, 403);
  assert.equal(nextCalled, false);
});

test('sets the doctor id from the verified user before continuing', async () => {
  const supabase = {
    auth: {
      getUser: async () => ({ data: { user: { id: 'auth-user-id' } }, error: null }),
    },
    from: () => ({
      select: () => ({
        eq: () => ({
          maybeSingle: async () => ({ data: { id: 'doctor-id' }, error: null }),
        }),
      }),
    }),
  };

  const { req, nextCalled, nextError } = await invokeMiddleware(supabase, 'Bearer valid-token');

  assert.equal(req.doctorId, 'doctor-id');
  assert.equal(nextCalled, true);
  assert.equal(nextError, undefined);
});
