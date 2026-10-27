import { Injectable } from '@angular/core';

/** Scoped to a single version page; no credential, permission or durable state. */
@Injectable()
export class ScenarioVersionMutationGate {
  private owner?: object;
  get busy(): boolean { return !!this.owner; }
  acquire(owner: object): boolean { if (this.owner) return false; this.owner = owner; return true; }
  release(owner: object): void { if (this.owner === owner) this.owner = undefined; }
}
