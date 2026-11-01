import 'zone.js';

import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { bootstrapApplication } from '@angular/platform-browser';
import { provideAnimations } from '@angular/platform-browser/animations';
import { provideRouter, withComponentInputBinding } from '@angular/router';

import { securityFailureInterceptor } from './app/core/services/security-failure.interceptor';
import { AppComponent } from './app/app.component';
import { routes } from './app/app.routes';

bootstrapApplication(AppComponent, {
  providers: [
    provideAnimations(),
    provideHttpClient(withInterceptors([securityFailureInterceptor])),
    provideRouter(routes, withComponentInputBinding())
  ]
}).catch((error) => console.error(error));
