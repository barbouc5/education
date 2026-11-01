import { Directive, ElementRef, Input, OnChanges, OnDestroy, Renderer2, inject } from '@angular/core';
import { SecurityAction, SecurityContextService } from '../../core/services/security-context.service';

/** Hide unavailable actions without overriding their independent business-state disabled binding. */
@Directive({ selector: '[eduPilotAction]', standalone: true })
export class SecurityActionDirective implements OnChanges, OnDestroy {
  @Input({ required: true }) eduPilotAction!: SecurityAction;
  @Input() securityProject?: string;
  private readonly security = inject(SecurityContextService);
  private readonly element = inject(ElementRef<HTMLElement>);
  private readonly renderer = inject(Renderer2);
  private readonly subscription = this.security.states$.subscribe(() => {
    if (this.eduPilotAction) this.security.ensure(this.securityProject);
    this.render();
  });
  private readonly stopClick = (event: Event) => {
    if (!this.allowed()) { event.preventDefault(); event.stopImmediatePropagation(); }
  };
  constructor() { this.element.nativeElement.addEventListener('click', this.stopClick, true); }
  ngOnChanges(): void { this.security.ensure(this.securityProject); this.render(); }
  private allowed(): boolean { return !!this.eduPilotAction && this.security.can(this.eduPilotAction, this.securityProject); }
  private render(): void {
    const allowed = this.allowed();
    this.renderer.setStyle(this.element.nativeElement, 'display', allowed ? null : 'none');
    this.renderer.setAttribute(this.element.nativeElement, 'aria-hidden', String(!allowed));
  }
  ngOnDestroy(): void {
    this.subscription.unsubscribe(); this.element.nativeElement.removeEventListener('click', this.stopClick, true);
  }
}
