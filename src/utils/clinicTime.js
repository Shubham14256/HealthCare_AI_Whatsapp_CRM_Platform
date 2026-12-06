import * as chrono from 'chrono-node';

export const CLINIC_TIME_ZONE = 'Asia/Kolkata';
const INDIA_UTC_OFFSET_MINUTES = 5 * 60 + 30;

export const getIndiaDateTimeParts = (date) => {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: CLINIC_TIME_ZONE,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(date);

  return Object.fromEntries(parts
    .filter(({ type }) => type !== 'literal')
    .map(({ type, value }) => [type, Number(value)]));
};

export const getIndiaDateString = (date) => {
  const { year, month, day } = getIndiaDateTimeParts(date);
  return `${year}-${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
};

export const getIndiaTimeString = (date) => {
  const { hour, minute, second } = getIndiaDateTimeParts(date);
  return `${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}:${String(second).padStart(2, '0')}`;
};

export const getIndiaDayOfWeek = (date) => {
  const { year, month, day } = getIndiaDateTimeParts(date);
  return new Date(Date.UTC(year, month - 1, day)).getUTCDay();
};

export const isWithinClinicHours = (date) => {
  const { hour, minute } = getIndiaDateTimeParts(date);
  const minutesAfterMidnight = hour * 60 + minute;
  return minutesAfterMidnight >= 9 * 60 && minutesAfterMidnight < 18 * 60;
};

export const parseDateTimeInIndia = (text, referenceInstant = new Date()) => {
  if (typeof text !== 'string' || Number.isNaN(referenceInstant.getTime())) {
    return null;
  }

  const { year, month, day, hour, minute, second } = getIndiaDateTimeParts(referenceInstant);
  const referenceDate = new Date(year, month - 1, day, hour, minute, second);
  const results = chrono.parse(text, referenceDate, { forwardDate: true });
  if (results.length === 0) {
    return null;
  }

  const parsed = results[0].start;
  const parsedDate = parsed.date();
  if (parsed.isCertain('timezoneOffset')) {
    return parsedDate;
  }

  const utcWallClock = Date.UTC(
    parsedDate.getFullYear(),
    parsedDate.getMonth(),
    parsedDate.getDate(),
    parsedDate.getHours(),
    parsedDate.getMinutes(),
    parsedDate.getSeconds(),
    parsedDate.getMilliseconds(),
  );
  return new Date(utcWallClock - INDIA_UTC_OFFSET_MINUTES * 60 * 1000);
};
