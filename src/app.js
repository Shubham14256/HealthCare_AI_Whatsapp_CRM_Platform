/**
 * Express Application Setup
 * Configures middleware and routes
 */

import express from 'express';
import cors from 'cors';
import webhookRoutes from './routes/webhookRoutes.js';
import liveChatRoutes from './routes/liveChatRoutes.js';
import supabase from './config/supabaseClient.js';
import { createAdminAuthMiddleware } from './middleware/adminAuth.js';
import { createDoctorAuthMiddleware } from './middleware/doctorAuth.js';
import {
  rescheduleAppointment,
  updateAppointmentStatus,
} from './services/patientService.js';

const app = express();

// CORS Configuration - Allow frontend to access API
const corsOptions = {
  origin: [
    'http://localhost:3001', // Local development
    'https://shubhstra-dashboard.vercel.app' // Production frontend
  ],
  credentials: true,
  methods: ['GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS'],
  allowedHeaders: ['Content-Type', 'Authorization']
};

app.use(cors(corsOptions));

// Preserve the exact request bytes so Meta webhook signatures can be verified.
app.use(express.json({
  verify: (req, res, buffer) => {
    req.rawBody = Buffer.from(buffer);
  },
}));
app.use(express.urlencoded({ extended: true })); // Parse URL-encoded bodies

// Health check endpoint
app.get('/', (req, res) => {
  res.status(200).json({
    status: 'success',
    message: 'Shubhstra Tech WhatsApp Automation Platform - API is running',
    version: '1.0.0',
    timestamp: new Date().toISOString()
  });
});

// Health check endpoint
app.get('/health', (req, res) => {
  res.status(200).json({
    status: 'healthy',
    uptime: process.uptime(),
    timestamp: new Date().toISOString()
  });
});

const getDoctorIdFromRequest = async (req, res) => {
  const authorization = req.get('authorization') || '';
  const token = authorization.match(/^Bearer\s+(.+)$/i)?.[1];
  if (!token) {
    res.status(401).json({ error: 'Authentication required' });
    return null;
  }

  const { data: { user }, error: authError } = await supabase.auth.getUser(token);
  if (authError || !user) {
    res.status(401).json({ error: 'Invalid authentication token' });
    return null;
  }

  const { data: doctor, error: doctorError } = await supabase
    .from('doctors')
    .select('id')
    .eq('auth_user_id', user.id)
    .maybeSingle();

  if (doctorError) throw doctorError;
  if (!doctor) {
    res.status(404).json({ error: 'Doctor account not found' });
    return null;
  }

  return doctor.id;
};

const doctorAuth = createDoctorAuthMiddleware(supabase);
const adminAuth = createAdminAuthMiddleware(supabase);

app.patch('/api/appointments/:appointmentId/status', async (req, res) => {
  try {
    const doctorId = await getDoctorIdFromRequest(req, res);
    if (!doctorId) return;

    const { status } = req.body || {};
    if (!['pending', 'confirmed', 'completed', 'cancelled', 'no_show'].includes(status)) {
      return res.status(400).json({ error: 'Invalid appointment status' });
    }

    const appointment = await updateAppointmentStatus(
      req.params.appointmentId,
      status,
      doctorId,
    );
    if (!appointment) {
      return res.status(404).json({ error: 'Appointment not found' });
    }

    return res.status(200).json({ data: appointment });
  } catch {
    console.error('Appointment status update failed');
    return res.status(500).json({ error: 'Could not update appointment status' });
  }
});

app.patch('/api/appointments/:appointmentId/reschedule', async (req, res) => {
  try {
    const doctorId = await getDoctorIdFromRequest(req, res);
    if (!doctorId) return;

    const { appointmentTime } = req.body || {};
    if (!appointmentTime || Number.isNaN(new Date(appointmentTime).getTime())) {
      return res.status(400).json({ error: 'A valid appointmentTime is required' });
    }

    const appointment = await rescheduleAppointment(
      req.params.appointmentId,
      appointmentTime,
      doctorId,
    );
    if (!appointment) {
      return res.status(404).json({ error: 'Appointment not found' });
    }

    return res.status(200).json({ data: appointment });
  } catch {
    console.error('Appointment rescheduling failed');
    return res.status(500).json({ error: 'Could not reschedule appointment' });
  }
});

// Trigger recall campaign manually
app.post('/api/trigger-recall', adminAuth, async (req, res) => {
  try {
    const { runPatientRecallJob } = await import('./services/cronService.js');
    await runPatientRecallJob();
    return res.json({ success: true, message: 'Recall campaign triggered successfully' });
  } catch {
    return res.status(500).json({ success: false, error: 'Could not trigger recall campaign' });
  }
});

// Generate and send patient report
app.post('/api/generate-report', doctorAuth, async (req, res) => {
  let pdfService;
  let pdfPath;
  try {
    const { patientId } = req.body || {};
    if (!patientId) {
      return res.status(400).json({ error: 'patientId is required' });
    }

    const { data: patient, error: patientError } = await supabase
      .from('patients')
      .select('id, phone_number')
      .eq('id', patientId)
      .eq('doctor_id', req.doctorId)
      .maybeSingle();

    if (patientError) throw patientError;
    if (!patient) return res.status(404).json({ error: 'Patient not found' });

    pdfService = await import('./services/pdfService.js');
    const whatsappService = await import('./services/whatsappService.js');
    pdfPath = await pdfService.generatePatientReport(patientId, req.doctorId);
    if (!pdfPath) {
      return res.status(500).json({ error: 'Could not generate patient report' });
    }

    await whatsappService.sendDocument(patient.phone_number, pdfPath, 'Patient_Report.pdf');
    return res.json({ success: true, message: 'Report generated and sent successfully' });
  } catch {
    return res.status(500).json({ success: false, error: 'Could not generate or send patient report' });
  } finally {
    if (pdfPath && pdfService) pdfService.deletePDF(pdfPath);
  }
});

// Webhook routes
app.use('/', webhookRoutes);

// Live Chat routes - Fixed infinite loop issue
app.use('/api/live-chat', liveChatRoutes);

// 404 handler
app.use((req, res) => {
  res.status(404).json({
    status: 'error',
    message: 'Route not found'
  });
});

// Global error handler
app.use((err, req, res, next) => {
  console.error('Unhandled API error');
  res.status(500).json({
    status: 'error',
    message: 'Internal server error',
    ...(process.env.NODE_ENV === 'development' && { error: err.message })
  });
});

export default app;
