import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, throwError } from 'rxjs';
import { SecurityContextService } from './security-context.service';

/** Revocation hints only: preserve the original HTTP refusal for the operation's own diagnostics. */
export const securityFailureInterceptor: HttpInterceptorFn = (request, next) => {
  const security = inject(SecurityContextService);
  return next(request).pipe(catchError((error: unknown) => {
    if (error instanceof HttpErrorResponse && [401, 403].includes(error.status)
        && request.url.startsWith('/api/') && !request.url.startsWith('/api/security/')) {
      const encodedProject = request.url.match(/^\/api\/test-projects\/([^/?]+)/)?.[1];
      let project: string | undefined;
      try { project = encodedProject ? decodeURIComponent(encodedProject) : undefined; } catch { /* Preserve the HTTP refusal even for a malformed URL. */ }
      security.refused(error.status, project);
    }
    return throwError(() => error);
  }));
};
