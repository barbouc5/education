import { Injectable } from '@angular/core';
import { Observable, catchError, forkJoin, map, of, switchMap } from 'rxjs';
import { PersistedRobotScenario, PersistedRobotScenarioVersionSummary } from '../../core/models/persisted-robot-scenario.models';
import { VersionedRobotExecution } from '../../core/models/versioned-robot-execution.models';
import { RobotScenarioWorkflowApiService } from '../../core/services/robot-scenario-workflow-api.service';
import { VersionedRobotExecutionApiService } from '../../core/services/versioned-robot-execution-api.service';
import { ProjectRobotCatalogService } from '../../core/services/project-robot-catalog.service';
import { RobotWorkflowHttpError } from '../../core/services/robot-workflow-http';
import { RobotCatalogApiError } from '../../core/services/project-robot-catalog.service';
import { ScenarioWorkflowEvidence, ScenarioWorkflowItem, WorkflowRead } from './scenario-workflow-center.models';

@Injectable({ providedIn: 'root' })
export class ScenarioWorkflowCenterService {
  constructor(private readonly workflow: RobotScenarioWorkflowApiService,
              private readonly executions: VersionedRobotExecutionApiService,
              private readonly catalogs: ProjectRobotCatalogService) {}

  load(projectId: string): Observable<ScenarioWorkflowItem[]> {
    return this.workflow.listScenarios(projectId).pipe(switchMap(scenarios => {
      if (!scenarios.length) return of([]);
      return forkJoin(scenarios.map(scenario => this.loadScenario(projectId, scenario)));
    }));
  }

  readDetails(projectId: string, item: ScenarioWorkflowItem): Observable<ScenarioWorkflowEvidence> {
    const eligibility$ = this.read(this.catalogs.getEligibility(projectId));
    const execution = this.latestExecution(item);
    const reports$ = execution ? this.read(this.executions.reports(projectId, execution.id)) : of(null);
    const version = this.currentVersion(item);
    if (!version) return forkJoin({ eligibility: eligibility$, reports: reports$, provenance: of(null), audits: of(null) });

    return this.read(this.workflow.getProvenance(projectId, item.scenario.id, version.id)).pipe(switchMap(provenance => {
      const audits$ = provenance.kind === 'AVAILABLE' && provenance.value.kind === 'DETERMINISTIC'
        ? this.read(this.workflow.getPreparationAudits(projectId, item.scenario.id, version.id))
        : of(null);
      return forkJoin({ eligibility: eligibility$, reports: reports$, provenance: of(provenance), audits: audits$ });
    }));
  }

  currentVersion(item: ScenarioWorkflowItem): PersistedRobotScenarioVersionSummary | undefined {
    return item.versions?.reduce<PersistedRobotScenarioVersionSummary | undefined>((latest, version) =>
      !latest || version.versionNumber > latest.versionNumber ? version : latest, undefined);
  }

  latestExecution(item: ScenarioWorkflowItem): VersionedRobotExecution | undefined {
    return item.executions?.reduce<VersionedRobotExecution | undefined>((latest, execution) =>
      !latest || Date.parse(execution.queuedAt) > Date.parse(latest.queuedAt) ? execution : latest, undefined);
  }

  private read<T>(source: Observable<T>): Observable<WorkflowRead<T>> {
    return source.pipe(map(value => ({ kind: 'AVAILABLE', value }) as WorkflowRead<T>), catchError(error => of({
      kind: 'UNAVAILABLE', code: error instanceof RobotWorkflowHttpError || error instanceof RobotCatalogApiError
        ? error.code : 'READ_UNAVAILABLE',
      message: error instanceof Error ? error.message : 'Lecture indisponible.'
    } as WorkflowRead<T>)));
  }

  private loadScenario(projectId: string, scenario: PersistedRobotScenario): Observable<ScenarioWorkflowItem> {
    return forkJoin({
      versions: this.workflow.listVersions(projectId, scenario.id).pipe(catchError(() => of(null))),
      executions: this.executions.listForScenario(projectId, scenario.id).pipe(catchError(() => of(null)))
    }).pipe(map(data => ({ scenario, ...data })));
  }
}
