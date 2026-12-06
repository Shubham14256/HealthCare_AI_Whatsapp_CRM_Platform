import supabase from '../config/supabaseClient.js';
import { CLINIC_TIME_ZONE } from '../utils/clinicTime.js';
import { getAppointmentReminderSchedule } from '../utils/reminderSchedule.js';

/**
 * Enqueue a reminder through the Supabase RPC so the outbox's unique key
 * deduplicates concurrent cron runs.
 */
export const enqueueReminder = async ({
  doctorId,
  patientId,
  appointmentId,
  type,
  payload,
  scheduledAt,
  idempotencyKey,
}) => {
  try {
    const { data, error } = await supabase.rpc('enqueue_reminder_event', {
      p_doctor_id: doctorId,
      p_patient_id: patientId,
      p_appointment_id: appointmentId,
      p_type: type,
      p_payload: payload,
      p_scheduled_at: scheduledAt,
      p_idempotency_key: idempotencyKey,
    });

    if (error) throw error;
    if (!data) throw new Error('Enqueue RPC did not return a reminder event ID');

    console.log(`✅ Reminder event enqueued (${type})`);
    return data;
  } catch (error) {
    console.error('❌ Error enqueueing reminder event:', {
      type,
      message: error.message,
    });
    throw error;
  }
};

export const cancelReminderEventsForAppointment = async (appointmentId) => {
  try {
    const { data, error } = await supabase.rpc('cancel_reminder_events_for_appointment', {
      p_appointment_id: appointmentId,
    });

    if (error) throw error;
    console.log(`✅ Reminder events cancelled for appointment ${appointmentId}`);
    return data;
  } catch (error) {
    console.error('❌ Error cancelling appointment reminder events:', {
      appointmentId,
      message: error.message,
    });
    throw error;
  }
};

export const enqueueAppointmentReminder = async ({
  doctorId,
  patientId,
  appointmentId,
  appointmentTime,
  languageCode = 'en',
  revision,
}) => {
  const appointmentDate = new Date(appointmentTime);
  if (Number.isNaN(appointmentDate.getTime())) {
    throw new Error('A valid appointment time is required to enqueue its reminder');
  }

  const scheduledAt = getAppointmentReminderSchedule(appointmentDate);
  if (!scheduledAt) {
    console.log(`ℹ️  Reminder not enqueued; the two-hour trigger has passed for ${appointmentId}`);
    return null;
  }

  const formattedTime = appointmentDate.toLocaleString('en-IN', {
    timeZone: CLINIC_TIME_ZONE,
    day: 'numeric',
    month: 'short',
    hour: '2-digit',
    minute: '2-digit',
  });

  return enqueueReminder({
    doctorId,
    patientId,
    appointmentId,
    type: 'APPOINTMENT_REMINDER',
    payload: {
      templateName: 'appointment_reminder',
      languageCode,
      components: [
        {
          type: 'body',
          parameters: [
            { type: 'text', text: '{{patientName}}' },
            { type: 'text', text: formattedTime },
            { type: 'text', text: '{{clinicName}}' },
          ],
        },
      ],
    },
    scheduledAt: scheduledAt.toISOString(),
    idempotencyKey: `appt:${appointmentId}:reminder:${revision || appointmentDate.toISOString()}`,
  });
};

export default {
  enqueueReminder,
  enqueueAppointmentReminder,
  cancelReminderEventsForAppointment,
};
