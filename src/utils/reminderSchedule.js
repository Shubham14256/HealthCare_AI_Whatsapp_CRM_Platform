const TWO_HOURS_MS = 2 * 60 * 60 * 1000;

export const getAppointmentReminderSchedule = (appointmentTime, now = new Date()) => {
  const appointmentDate = new Date(appointmentTime);
  if (Number.isNaN(appointmentDate.getTime()) || Number.isNaN(now.getTime())) {
    throw new Error('Valid appointment and current times are required');
  }

  const scheduledAt = new Date(appointmentDate.getTime() - TWO_HOURS_MS);
  return scheduledAt.getTime() < now.getTime() ? null : scheduledAt;
};
