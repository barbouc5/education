import { Injectable, signal } from '@angular/core';

export type NotificationTone = 'success' | 'error' | 'warning' | 'info';
export interface UiNotification {
  id: number;
  tone: NotificationTone;
  message: string;
  title?: string;
  durationMs: number;
}
export const NOTIFICATION_DURATION: Record<NotificationTone, number> = {
  success: 5000, info: 8000, warning: 8000, error: 10000
};

/** One visible notification: identical active messages neither stack nor restart their timer. */
@Injectable({ providedIn: 'root' })
export class UiNotificationService {
  private nextId = 0;
  private readonly state = signal<readonly UiNotification[]>([]);
  readonly notices = this.state.asReadonly();

  show(tone: NotificationTone, message: string, options: { title?: string; durationMs?: number } = {}): void {
    if (!message.trim()) return;
    const durationMs = options.durationMs ?? NOTIFICATION_DURATION[tone];
    const current = this.state()[0];
    if (current?.tone === tone && current.message === message && current.title === options.title
      && current.durationMs === durationMs) return;
    this.state.set([{ id: ++this.nextId, tone, message, title: options.title, durationMs }]);
  }
  dismiss(id?: number): void {
    if (id === undefined || this.state()[0]?.id === id) this.state.set([]);
  }
}
