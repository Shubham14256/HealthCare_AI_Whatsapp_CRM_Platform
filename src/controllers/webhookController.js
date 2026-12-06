/**
 * Webhook Controller
 * Handles WhatsApp Cloud API webhook verification and incoming messages
 */

import { getDoctorByPhone } from '../services/doctorService.js';
import { handleIncomingMessage, handleInteractiveResponse } from './messageHandler.js';
import { upsertPatient } from '../services/patientService.js';

/**
 * Verify WhatsApp webhook (GET request)
 * Meta sends a GET request with hub.mode, hub.verify_token, and hub.challenge
 */
export const verifyWebhook = (req, res) => {
  try {
    const mode = req.query['hub.mode'];
    const token = req.query['hub.verify_token'];
    const challenge = req.query['hub.challenge'];

    // Check if mode and token are present
    if (!mode || !token) {
      return res.status(400).send('Missing required parameters');
    }

    // Verify the mode and token
    if (mode === 'subscribe' && token === process.env.WEBHOOK_VERIFY_TOKEN) {
      return res.status(200).send(challenge);
    }

    return res.status(403).send('Forbidden');
  } catch {
    console.error('Webhook verification failed');
    return res.status(500).send('Internal Server Error');
  }
};

/**
 * Handle incoming WhatsApp messages (POST request)
 * Identifies the clinic without logging patient message contents.
 */
export const receiveMessage = async (req, res) => {
  try {
    const body = req.body;

    // Check if this is a WhatsApp message event
    if (body.object === 'whatsapp_business_account') {
      // Extract metadata and messages
      if (body.entry && body.entry[0]?.changes && body.entry[0].changes[0]?.value) {
        const value = body.entry[0].changes[0].value;
        const metadata = value.metadata;
        const messages = value.messages;
        const statuses = value.statuses;

        // CRITICAL: Ignore status updates (read/delivered receipts)
        if (statuses && statuses.length > 0) {
          return res.status(200).send('STATUS_RECEIVED');
        }

        // Only process if there are actual messages
        if (!messages || messages.length === 0) {
          return res.status(200).send('NO_MESSAGES');
        }

        // Extract the display_phone_number (the doctor's WhatsApp Business number)
        const displayPhoneNumber = metadata?.display_phone_number;

        if (displayPhoneNumber) {
          try {
            // Check if this phone number belongs to a registered doctor
            const doctor = await getDoctorByPhone(displayPhoneNumber);

            if (!doctor) {
              // Still return 200 to prevent Meta retries
              return res.status(200).send('UNKNOWN_DOCTOR');
            }

            // Extract patient information from contacts
            const contacts = value.contacts;
            let patientName = null;
            
            if (contacts && contacts.length > 0 && contacts[0].profile) {
              patientName = contacts[0].profile.name;
            }

            // Process incoming messages
            if (messages && messages.length > 0) {
              for (const message of messages) {
                try {
                  // Upsert patient in database
                  await upsertPatient(message.from, doctor.id, patientName);

                  // Handle text messages
                  if (message.type === 'text' && message.text?.body) {
                    const messageBody = message.text.body.trim();
                    // Process the message and send appropriate response
                    await handleIncomingMessage(message.from, messageBody, doctor);
                    
                  } else if (message.type === 'image' && message.image) {
                    // Handle image messages (medical reports)
                    // Import image handler
                    const { handleImageMessage } = await import('./messageHandler.js');
                    await handleImageMessage(message.from, message.image, doctor);
                    
                  } else if (message.type === 'interactive') {
                    // Handle interactive message responses (button/list clicks)
                    const responseId = message.interactive?.list_reply?.id || message.interactive?.button_reply?.id;
                    if (responseId) {
                      // Handle interactive responses
                      await handleInteractiveResponse(message.from, message.interactive, doctor);
                    }
                    
                  }
                } catch {
                  console.error('Failed to process an incoming webhook message');
                  // Continue processing other messages
                }
              }
            }
          } catch {
            console.error('Webhook processing failed while resolving its clinic');
            // Return 200 to prevent Meta retries during database outages
            return res.status(200).send('DATABASE_ERROR_LOGGED');
          }
        }
      }

      // Acknowledge receipt of the webhook
      return res.status(200).send('EVENT_RECEIVED');
    }

    // If not a WhatsApp event, return 404
    return res.status(404).send('Not Found');
  } catch {
    console.error('Webhook event processing failed');
    return res.status(500).send('Internal Server Error');
  }
};
