import { createClient } from '@supabase/supabase-js';
import { createDoctorHandler } from './handler.js';
import { createInMemoryRateLimiter } from './rateLimit.js';

const rateLimiter = createInMemoryRateLimiter(10, 60_000);

export const POST = createDoctorHandler({
  createSupabaseClient: createClient,
  rateLimiter,
});
