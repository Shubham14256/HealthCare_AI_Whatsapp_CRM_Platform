'use client';

import { useCallback, useEffect, useState } from 'react';
import { AlertCircle, Bell, ChevronLeft, ChevronRight, RotateCcw } from 'lucide-react';
import Sidebar from '@/components/Sidebar';
import { supabase } from '@/lib/supabaseClient';

type ReminderStatus =
  | 'PENDING'
  | 'PROCESSING'
  | 'SENT'
  | 'FAILED'
  | 'DEAD'
  | 'SKIPPED';

type NotificationType =
  | 'APPOINTMENT_REMINDER'
  | 'PAYMENT_REMINDER'
  | 'PATIENT_RECALL';

interface Reminder {
  id: string;
  patientId: string;
  appointmentId: string | null;
  type: NotificationType;
  status: ReminderStatus;
  attempts: number;
  maxAttempts: number;
  nextAttemptAt: string | null;
  createdAt: string;
  sentAt: string | null;
  lastError: string | null;
}

interface DeadLetter {
  id: string;
  outboxId: string;
  type: NotificationType;
  attempts: number;
  lastError: string | null;
  movedAt: string;
}

interface PageResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

interface ApiError {
  message?: string;
  error?: string;
}

type Tab = 'reminders' | 'dead-letters';
type StatusFilter = 'ALL' | ReminderStatus;

const PAGE_SIZE = 20;
const REMINDER_API_URL = (
  process.env.NEXT_PUBLIC_REMINDER_API_URL || 'http://localhost:8080'
).replace(/\/+$/, '');

const formatDate = (value: string | null) => {
  if (!value) return '—';
  const date = new Date(value);
  return Number.isNaN(date.getTime())
    ? '—'
    : date.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
};

const formatType = (type: NotificationType) =>
  type.toLowerCase().replaceAll('_', ' ');

const statusClass = (status: ReminderStatus) => {
  switch (status) {
    case 'SENT':
      return 'bg-green-100 text-green-800';
    case 'PENDING':
      return 'bg-yellow-100 text-yellow-800';
    case 'PROCESSING':
      return 'bg-blue-100 text-blue-800';
    case 'FAILED':
    case 'DEAD':
      return 'bg-red-100 text-red-800';
    case 'SKIPPED':
      return 'bg-gray-100 text-gray-700';
    default:
      return 'bg-gray-100 text-gray-700';
  }
};

async function authenticatedFetch<T>(path: string, method: 'GET' | 'POST' = 'GET') {
  const { data: { session }, error: sessionError } = await supabase.auth.getSession();
  if (sessionError) throw new Error(sessionError.message);
  if (!session?.access_token) {
    throw new Error('Your session has expired. Sign in again to view reminders.');
  }

  const response = await fetch(`${REMINDER_API_URL}${path}`, {
    method,
    headers: {
      Authorization: `Bearer ${session.access_token}`,
      Accept: 'application/json',
      ...(method === 'POST' ? { 'Content-Type': 'application/json' } : {}),
    },
  });

  if (!response.ok) {
    const body = await response.json().catch(() => null) as ApiError | null;
    throw new Error(body?.message || body?.error || `Reminder API request failed (${response.status})`);
  }

  return response.json() as Promise<T>;
}

export default function RemindersPage() {
  const [tab, setTab] = useState<Tab>('reminders');
  const [status, setStatus] = useState<StatusFilter>('ALL');
  const [page, setPage] = useState(0);
  const [reminders, setReminders] = useState<PageResponse<Reminder> | null>(null);
  const [deadLetters, setDeadLetters] = useState<PageResponse<DeadLetter> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [retryingId, setRetryingId] = useState<string | null>(null);
  const [retryQueuedIds, setRetryQueuedIds] = useState<Set<string>>(new Set());
  const [retryError, setRetryError] = useState<{ id: string; message: string } | null>(null);

  const loadPage = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
      if (tab === 'reminders') {
        if (status !== 'ALL') params.set('status', status);
        const result = await authenticatedFetch<PageResponse<Reminder>>(
          `/api/v1/reminders?${params.toString()}`,
        );
        setReminders(result);
      } else {
        const result = await authenticatedFetch<PageResponse<DeadLetter>>(
          `/api/v1/reminders/dead-letter?${params.toString()}`,
        );
        setDeadLetters(result);
      }
    } catch (loadError) {
      setError(loadError instanceof Error ? loadError.message : 'Could not load reminders.');
    } finally {
      setLoading(false);
    }
  }, [page, status, tab]);

  useEffect(() => {
    void loadPage();
  }, [loadPage]);

  const changeTab = (nextTab: Tab) => {
    setTab(nextTab);
    setPage(0);
    setError(null);
    setRetryError(null);
  };

  const handleRetry = async (eventId: string) => {
    setRetryingId(eventId);
    setRetryError(null);
    try {
      const result = await authenticatedFetch<{ id: string; status: ReminderStatus }>(
        `/api/v1/reminders/${eventId}/retry`,
        'POST',
      );
      if (result.status !== 'PENDING') {
        throw new Error('The reminder API did not queue this event for retry.');
      }
      setRetryQueuedIds((current) => new Set(current).add(eventId));
    } catch (retryRequestError) {
      setRetryError({
        id: eventId,
        message: retryRequestError instanceof Error
          ? retryRequestError.message
          : 'Could not retry this reminder.',
      });
    } finally {
      setRetryingId(null);
    }
  };

  const currentPage = tab === 'reminders' ? reminders : deadLetters;
  const totalPages = currentPage?.totalPages ?? 0;
  const totalElements = currentPage?.totalElements ?? 0;
  const canGoBack = page > 0;
  const canGoForward = page + 1 < totalPages;

  return (
    <div className="min-h-screen bg-gray-50">
      <Sidebar />
      <main className="p-4 pt-20 md:ml-64 md:p-8 md:pt-8">
        <header className="mb-6">
          <h1 className="text-2xl font-bold text-gray-800 md:text-3xl">Reminders</h1>
          <p className="mt-1 text-sm text-gray-600">
            View delivery status and retry reminders that need attention.
          </p>
        </header>

        <div className="mb-5 flex border-b border-gray-200" role="tablist" aria-label="Reminder views">
          <button
            type="button"
            role="tab"
            aria-selected={tab === 'reminders'}
            onClick={() => changeTab('reminders')}
            className={`border-b-2 px-4 py-3 text-sm font-medium ${
              tab === 'reminders'
                ? 'border-primary-600 text-primary-700'
                : 'border-transparent text-gray-500 hover:text-gray-700'
            }`}
          >
            All reminders
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={tab === 'dead-letters'}
            onClick={() => changeTab('dead-letters')}
            className={`border-b-2 px-4 py-3 text-sm font-medium ${
              tab === 'dead-letters'
                ? 'border-primary-600 text-primary-700'
                : 'border-transparent text-gray-500 hover:text-gray-700'
            }`}
          >
            Dead letters
          </button>
        </div>

        {tab === 'reminders' && (
          <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
            <label className="flex items-center gap-2 text-sm font-medium text-gray-700">
              Status
              <select
                value={status}
                onChange={(event) => {
                  setStatus(event.target.value as StatusFilter);
                  setPage(0);
                }}
                className="rounded-lg border border-gray-300 bg-white px-3 py-2 text-sm"
              >
                <option value="ALL">All statuses</option>
                <option value="PENDING">Pending</option>
                <option value="PROCESSING">Processing</option>
                <option value="SENT">Sent</option>
                <option value="FAILED">Failed</option>
                <option value="DEAD">Dead</option>
                <option value="SKIPPED">Skipped</option>
              </select>
            </label>
            <p className="text-sm text-gray-500">{totalElements} reminder(s)</p>
          </div>
        )}

        {error && (
          <div className="mb-4 flex items-start gap-2 rounded-lg border border-red-200 bg-red-50 p-4 text-sm text-red-800" role="alert">
            <AlertCircle className="mt-0.5 h-5 w-5 shrink-0" />
            <div className="flex-1">{error}</div>
            <button type="button" onClick={() => void loadPage()} className="font-semibold underline">
              Try again
            </button>
          </div>
        )}

        <section className="overflow-hidden rounded-xl bg-white shadow-sm">
          {loading ? (
            <div className="flex min-h-56 items-center justify-center" aria-live="polite">
              <div className="h-9 w-9 animate-spin rounded-full border-4 border-gray-200 border-t-primary-600" />
              <span className="sr-only">Loading reminders</span>
            </div>
          ) : tab === 'reminders' ? (
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-gray-200">
                <thead className="bg-gray-50">
                  <tr>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Type</th>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Status</th>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Attempts</th>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Created</th>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Next attempt</th>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Last error</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-gray-100">
                  {(reminders?.items ?? []).map((reminder) => (
                    <tr key={reminder.id} className="hover:bg-gray-50">
                      <td className="whitespace-nowrap px-5 py-4 text-sm capitalize text-gray-800">
                        {formatType(reminder.type)}
                      </td>
                      <td className="whitespace-nowrap px-5 py-4">
                        <span className={`rounded-full px-2.5 py-1 text-xs font-semibold ${statusClass(reminder.status)}`}>
                          {reminder.status}
                        </span>
                      </td>
                      <td className="whitespace-nowrap px-5 py-4 text-sm text-gray-600">
                        {reminder.attempts} / {reminder.maxAttempts}
                      </td>
                      <td className="whitespace-nowrap px-5 py-4 text-sm text-gray-600">
                        {formatDate(reminder.createdAt)}
                      </td>
                      <td className="whitespace-nowrap px-5 py-4 text-sm text-gray-600">
                        {reminder.status === 'SENT' ? formatDate(reminder.sentAt) : formatDate(reminder.nextAttemptAt)}
                      </td>
                      <td className="max-w-xs px-5 py-4 text-sm text-red-700">
                        <span className="line-clamp-2">{reminder.lastError || '—'}</span>
                      </td>
                    </tr>
                  ))}
                  {!loading && reminders?.items.length === 0 && (
                    <tr>
                      <td colSpan={6} className="px-5 py-14 text-center text-sm text-gray-500">
                        <Bell className="mx-auto mb-2 h-8 w-8 text-gray-300" />
                        No reminders found for this filter.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="min-w-full divide-y divide-gray-200">
                <thead className="bg-gray-50">
                  <tr>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Type</th>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Attempts</th>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Error</th>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Moved to dead letters</th>
                    <th className="px-5 py-3 text-left text-xs font-semibold uppercase text-gray-500">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-gray-100">
                  {(deadLetters?.items ?? []).map((letter) => {
                    const queued = retryQueuedIds.has(letter.outboxId);
                    return (
                      <tr key={letter.id} className="align-top hover:bg-gray-50">
                        <td className="whitespace-nowrap px-5 py-4 text-sm capitalize text-gray-800">
                          {formatType(letter.type)}
                        </td>
                        <td className="whitespace-nowrap px-5 py-4 text-sm text-gray-600">
                          {letter.attempts}
                        </td>
                        <td className="min-w-64 px-5 py-4 text-sm text-red-700">
                          {letter.lastError || 'No error details were recorded.'}
                        </td>
                        <td className="whitespace-nowrap px-5 py-4 text-sm text-gray-600">
                          {formatDate(letter.movedAt)}
                        </td>
                        <td className="whitespace-nowrap px-5 py-4">
                          {queued ? (
                            <span className="text-sm font-medium text-green-700">Retry queued</span>
                          ) : (
                            <button
                              type="button"
                              onClick={() => void handleRetry(letter.outboxId)}
                              disabled={retryingId === letter.outboxId}
                              className="inline-flex items-center gap-2 rounded-lg bg-primary-600 px-3 py-2 text-sm font-medium text-white hover:bg-primary-700 disabled:cursor-not-allowed disabled:opacity-60"
                            >
                              <RotateCcw className={`h-4 w-4 ${retryingId === letter.outboxId ? 'animate-spin' : ''}`} />
                              {retryingId === letter.outboxId ? 'Retrying...' : 'Retry'}
                            </button>
                          )}
                          {retryError?.id === letter.outboxId && (
                            <p className="mt-2 max-w-56 whitespace-normal text-xs text-red-700" role="alert">
                              {retryError.message}
                            </p>
                          )}
                        </td>
                      </tr>
                    );
                  })}
                  {!loading && deadLetters?.items.length === 0 && (
                    <tr>
                      <td colSpan={5} className="px-5 py-14 text-center text-sm text-gray-500">
                        No dead-letter reminders.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          )}

          {!loading && !error && (
            <footer className="flex items-center justify-between border-t border-gray-100 px-5 py-4">
              <span className="text-sm text-gray-500">
                Page {totalPages === 0 ? 0 : page + 1} of {totalPages}
              </span>
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => setPage((current) => Math.max(0, current - 1))}
                  disabled={!canGoBack}
                  className="inline-flex items-center gap-1 rounded-lg border border-gray-300 px-3 py-2 text-sm text-gray-700 disabled:cursor-not-allowed disabled:opacity-40"
                >
                  <ChevronLeft className="h-4 w-4" />
                  Previous
                </button>
                <button
                  type="button"
                  onClick={() => setPage((current) => current + 1)}
                  disabled={!canGoForward}
                  className="inline-flex items-center gap-1 rounded-lg border border-gray-300 px-3 py-2 text-sm text-gray-700 disabled:cursor-not-allowed disabled:opacity-40"
                >
                  Next
                  <ChevronRight className="h-4 w-4" />
                </button>
              </div>
            </footer>
          )}
        </section>
      </main>
    </div>
  );
}
