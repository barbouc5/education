import { CommonModule, DOCUMENT } from '@angular/common';
import { Component, ElementRef, InjectionToken, Input, Output, EventEmitter, NgZone, OnDestroy, OnInit, inject } from '@angular/core';
import { SchedulerLike, Subscription, asyncScheduler, timer } from 'rxjs';
import { NotificationTone, NOTIFICATION_DURATION, UiNotificationService } from './ui-notification.service';
import { UiMessageComponent } from './ui-message.component';

export const UI_TOAST_SCHEDULER = new InjectionToken<SchedulerLike>('UI_TOAST_SCHEDULER', { providedIn: 'root', factory: () => asyncScheduler });

@Component({
  selector: 'app-ui-toast', standalone: true, imports: [CommonModule, UiMessageComponent],
  template: `<div *ngIf="visible" class="toast-shell" [class.is-closing]="closing" [attr.aria-hidden]="closing ? 'true' : null">
    <app-ui-message [tone]="tone === 'error' ? 'danger' : tone"><div class="toast-content">
      <svg class="info-icon" aria-hidden="true" viewBox="0 0 24 24">
        <circle cx="12" cy="12" r="9"/>
        <path *ngIf="tone === 'success'" d="m7 12 3 3 7-7"/>
        <path *ngIf="tone === 'error'" d="m8 8 8 8m0-8-8 8"/>
        <path *ngIf="tone === 'warning'" d="M12 6v8m0 3v1"/>
        <path *ngIf="tone === 'info'" d="M12 11v6M12 7v1"/>
      </svg>
      <span><strong *ngIf="title" class="toast-title">{{title}}</strong>{{message}}</span>
      <button class="ghost-button close-button" type="button" aria-label="Fermer la notification" [disabled]="closing" (click)="close()"><span aria-hidden="true">×</span></button>
    </div></app-ui-message>
  </div>`,
  styles: [`
    :host{position:fixed;top:var(--ui-toast-top,16px);right:16px;z-index:40;width:min(400px,calc(100vw - 32px));max-height:calc(100dvh - var(--ui-toast-top,16px) - 16px);overflow:auto}
    .toast-shell{border-radius:10px;box-shadow:var(--box-shadow-soft);animation:toast-enter .18s ease;transition:opacity .18s ease,transform .18s ease}
    .toast-shell.is-closing{opacity:0;transform:translateY(-6px);pointer-events:none}
    .toast-content{display:grid;grid-template-columns:18px minmax(0,1fr) 28px;gap:10px;align-items:start;font-size:13px;line-height:1.5}
    .info-icon{width:18px;height:18px;margin-top:3px;fill:none;stroke:currentColor;stroke-width:1.75}
    .toast-title{display:block;margin-bottom:3px}.toast-content .close-button:focus-visible{outline:var(--ui-focus);outline-offset:2px}
    .toast-content .close-button{appearance:none;cursor:pointer;border:0;background:transparent;margin:0;padding:0;width:28px;min-height:28px;color:var(--color-text-secondary);font-size:22px;line-height:1}
    @keyframes toast-enter{from{opacity:0;transform:translateY(-6px)}to{opacity:1;transform:translateY(0)}}
    @media(max-width:600px){:host{right:12px;width:calc(100vw - 24px)}.toast-content{gap:8px}}
    @media(prefers-reduced-motion:reduce){.toast-shell{animation:none;transition:none}}
  `]
})
export class UiToastComponent implements OnInit, OnDestroy {
  @Input({ required: true }) message!: string;
  @Input() tone: NotificationTone = 'info';
  @Input() title?: string;
  @Input() durationMs?: number;
  @Output() dismissed = new EventEmitter<void>();
  visible = true;
  closing = false;
  private readonly zone = inject(NgZone);
  private readonly scheduler = inject(UI_TOAST_SCHEDULER);
  private readonly document = inject(DOCUMENT);
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef);
  private timeout?: Subscription;
  private removal?: Subscription;
  private observer?: ResizeObserver;
  private readonly position = () => {
    const bottom = this.document.querySelector('.topbar')?.getBoundingClientRect().bottom ?? 0;
    this.element.nativeElement.style.setProperty('--ui-toast-top', `${Math.max(16, bottom + 12)}px`);
  };

  ngOnInit(): void {
    // Notification timers must not hold Angular's page stability open.
    this.zone.runOutsideAngular(() => {
      this.position();
      const header = this.document.querySelector('.topbar');
      if (header && typeof ResizeObserver !== 'undefined') {
        this.observer = new ResizeObserver(this.position); this.observer.observe(header);
      }
      this.document.defaultView?.addEventListener('resize', this.position);
      this.document.defaultView?.addEventListener('scroll', this.position, { passive: true });
      this.timeout = timer(Math.max(0, this.durationMs ?? NOTIFICATION_DURATION[this.tone]), this.scheduler).subscribe(() => this.zone.run(() => this.close()));
    });
  }

  close(): void {
    if (this.closing || !this.visible) return;
    this.timeout?.unsubscribe(); this.closing = true;
    this.zone.runOutsideAngular(() => {
      this.removal = timer(180, this.scheduler).subscribe(() => this.zone.run(() => { this.visible = false; this.dismissed.emit(); }));
    });
  }

  ngOnDestroy(): void {
    this.timeout?.unsubscribe(); this.removal?.unsubscribe(); this.observer?.disconnect();
    this.document.defaultView?.removeEventListener('resize', this.position);
    this.document.defaultView?.removeEventListener('scroll', this.position);
  }
}

/** A single application outlet also makes replacement destroy the previous toast and its timers. */
@Component({
  selector: 'app-ui-toast-outlet', standalone: true, imports: [UiToastComponent],
  template: `
    @for (notice of notifications.notices(); track notice.id) {
      <app-ui-toast [message]="notice.message" [tone]="notice.tone" [title]="notice.title"
        [durationMs]="notice.durationMs" (dismissed)="notifications.dismiss(notice.id)" />
    }
  `
})
export class UiToastOutletComponent {
  readonly notifications = inject(UiNotificationService);
}
