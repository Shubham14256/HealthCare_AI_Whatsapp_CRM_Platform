/**
 * Handle a missed-call recovery message for a patient owned by the authenticated doctor.
 */

import { getDoctorById } from '../services/doctorService.js';
import { getPatientByPhoneForDoctor } from '../services/patientService.js';
import { sendListMessage, sendTemplateMessage } from '../services/whatsappService.js';

export const handleMissedCall = async (req, res) => {
  try {
    const patientPhoneNumber = typeof req.body?.patient_phone_number === 'string'
      ? req.body.patient_phone_number.trim()
      : '';
    if (!patientPhoneNumber) {
      return res.status(400).json({
        status: 'error',
        message: 'patient_phone_number is required',
      });
    }

    const [doctor, patient] = await Promise.all([
      getDoctorById(req.doctorId),
      getPatientByPhoneForDoctor(patientPhoneNumber, req.doctorId),
    ]);

    if (!doctor || !patient) {
      return res.status(404).json({ status: 'error', message: 'Patient not found' });
    }

    const clinicName = doctor.clinic_name || `Dr. ${doctor.name}'s Clinic`;
    const bodyText =
      `Hello! 👋\n\n` +
      `We noticed a missed call from you at *${clinicName}*.\n\n` +
      `We are currently attending other patients. Would you like to book an appointment? 👇`;
    const sections = [
      {
        title: 'Quick Actions',
        rows: [
          { id: 'book_appt', title: '📅 Book Now', description: 'Schedule an appointment' },
          { id: 'emergency', title: '🚑 Urgent', description: 'Need immediate assistance' },
        ],
      },
    ];

    try {
      await sendListMessage(patient.phone_number, clinicName, bodyText, sections, doctor);
      return res.status(200).json({
        status: 'success',
        message: 'Recovery message sent',
        message_type: 'interactive',
      });
    } catch (sendError) {
      if (sendError.whatsappError?.code !== 131047) {
        return res.status(502).json({
          status: 'error',
          message: 'Failed to send recovery message',
        });
      }

      const components = [{
        type: 'body',
        parameters: [{ type: 'text', text: clinicName }],
      }];

      try {
        await sendTemplateMessage(
          patient.phone_number,
          'missed_call_recovery',
          'en_US',
          components,
          doctor,
        );
        return res.status(200).json({
          status: 'success',
          message: 'Recovery message sent via template',
          message_type: 'template',
        });
      } catch {
        return res.status(502).json({
          status: 'error',
          message: 'Failed to send recovery message',
        });
      }
    }
  } catch {
    return res.status(500).json({
      status: 'error',
      message: 'Unable to process missed-call request',
    });
  }
};
