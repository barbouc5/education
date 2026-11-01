import { BehaviorSubject } from 'rxjs';
import { SecurityContextService } from '../services/security-context.service';

/** Business/UI fixtures explicitly grant actions; the dedicated security suite tests real authorization hints. */
export function securityContextFixtureProvider() {
  return { provide: SecurityContextService, useValue: {
    states$: new BehaviorSubject({}), selectedProject: '', can: () => true,
    ensure: () => {}, load: () => {}, selectProject: () => {}
  } };
}
