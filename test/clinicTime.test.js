import test from 'node:test';
import assert from 'node:assert/strict';
import {
  isWithinClinicHours,
  parseDateTimeInIndia,
} from '../src/utils/clinicTime.js';
import { getAppointmentReminderSchedule } from '../src/utils/reminderSchedule.js';

test('parses 3pm as Asia/Kolkata time regardless of server timezone', () => {
  const originalTimezone = process.env.TZ;
  const referenceInstant = new Date('2026-12-05T03:30:00.000Z');

  try {
    for (const timezone of ['UTC', 'America/Los_Angeles']) {
      process.env.TZ = timezone;
      const parsed = parseDateTimeInIndia('3pm', referenceInstant);
      assert.equal(parsed.toISOString(), '2026-12-05T09:30:00.000Z');
    }
  } finally {
    if (originalTimezone === undefined) {
      delete process.env.TZ;
    } else {
      process.env.TZ = originalTimezone;
    }
  }
});

test('clinic appointment hours include 9:00 and exclude 18:00 in India time', () => {
  const indiaTime = (hour, minute) => new Date(
    Date.UTC(2026, 11, 5, hour, minute) - (5 * 60 + 30) * 60 * 1000,
  );

  assert.equal(isWithinClinicHours(indiaTime(9, 0)), true);
  assert.equal(isWithinClinicHours(indiaTime(17, 59)), true);
  assert.equal(isWithinClinicHours(indiaTime(8, 59)), false);
  assert.equal(isWithinClinicHours(indiaTime(18, 0)), false);
});

test('does not schedule an appointment reminder when its two-hour trigger is past', () => {
  const now = new Date('2026-12-05T09:00:00.000Z');

  assert.equal(
    getAppointmentReminderSchedule('2026-12-05T10:59:59.999Z', now),
    null,
  );
  assert.equal(
    getAppointmentReminderSchedule('2026-12-05T11:00:00.000Z', now).toISOString(),
    now.toISOString(),
  );
});
