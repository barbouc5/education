import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { ExecutionHistoryFilters, ExecutionHistoryPage, PersistedExecutionReport, PersistedRobotExecution, RobotExecutionComparison } from '../models/robot-execution-history.models';

@Injectable({providedIn:'root'})
export class RobotExecutionHistoryService {
  constructor(private readonly http:HttpClient) {}
  history(projectId:string, filters:ExecutionHistoryFilters) {
    let params=new HttpParams(); Object.entries(filters).forEach(([key,value])=>{if(value!==undefined&&value!==null&&value!=='')params=params.set(key,String(value));});
    return this.http.get<ExecutionHistoryPage>(`/api/test-projects/${encodeURIComponent(projectId)}/robot-executions`,{params});
  }
  reports(projectId:string, executionId:string) { return this.http.get<PersistedExecutionReport[]>(`/api/test-projects/${encodeURIComponent(projectId)}/robot-executions/${encodeURIComponent(executionId)}/reports`); }
  get(projectId:string, executionId:string) { return this.http.get<PersistedRobotExecution>(`/api/test-projects/${encodeURIComponent(projectId)}/robot-executions/${encodeURIComponent(executionId)}`); }
  compare(projectId:string, left:string, right:string) {
    const params=new HttpParams().set('left',left).set('right',right);
    return this.http.get<RobotExecutionComparison>(`/api/test-projects/${encodeURIComponent(projectId)}/robot-executions/compare`,{params});
  }
}
