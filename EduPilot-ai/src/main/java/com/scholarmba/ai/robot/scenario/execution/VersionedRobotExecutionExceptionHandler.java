package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException;
import com.scholarmba.ai.robot.execution.model.RobotRunnerTimeoutException;
import com.scholarmba.ai.robot.execution.model.RobotRunnerUnavailableException;
import com.scholarmba.ai.robot.execution.model.InvalidRobotExecutionException;
import com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementException;
import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestControllerAdvice(assignableTypes=VersionedRobotExecutionController.class)
public class VersionedRobotExecutionExceptionHandler {
 @ExceptionHandler(RobotScenarioManagementException.class) ResponseEntity<Map<String,String>> domain(RobotScenarioManagementException e){
  int status=e.code().endsWith("NOT_FOUND")?404:e.code().endsWith("INVALID")?400:409;
  return ResponseEntity.status(status).body(Map.of("code",e.code(),"message",e.getMessage()));
 }
 @ExceptionHandler(PreviewException.class) ResponseEntity<Map<String,String>> admission(PreviewException e){
  return ResponseEntity.status(e.status()).body(Map.of("code",e.code(),"message",e.code()));
 }
 @ExceptionHandler(ProjectRobotCatalogUnavailableException.class) ResponseEntity<Map<String,String>> catalog(ProjectRobotCatalogUnavailableException e){
  Map<String,String> body = new java.util.LinkedHashMap<>();
  body.put("code", "PROJECT_ROBOT_CATALOG_UNAVAILABLE");
  body.put("message", "Catalogue Robot indisponible");
  if (e.catalogEligibilityStatus() != null) body.put("catalogEligibilityStatus", e.catalogEligibilityStatus());
  return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.copyOf(body));
 }
 @ExceptionHandler(RobotRunnerTimeoutException.class) ResponseEntity<Map<String,String>> timeout(){return error(504,"RUNNER_TIMEOUT","Runner indisponible dans le délai imparti");}
 @ExceptionHandler(RobotRunnerUnavailableException.class) ResponseEntity<Map<String,String>> runner(){return error(502,"RUNNER_UNAVAILABLE","Runner indisponible");}
 @ExceptionHandler(InvalidRobotExecutionException.class) ResponseEntity<Map<String,String>> rejected(InvalidRobotExecutionException e){
   Map<String,String> body = new java.util.LinkedHashMap<>();
   body.put("code", "RUNNER_REJECTED_VERIFIED_EXECUTION");
   body.put("message", "Le Runner a refuse la demande d execution verifiee");
   if (e.runnerStatus() != null) body.put("runnerStatus", e.runnerStatus().toString());
   if (e.runnerCode() != null) body.put("runnerCode", e.runnerCode());
   return ResponseEntity.status(502).body(body);
 }
 private ResponseEntity<Map<String,String>> error(int s,String c,String m){return ResponseEntity.status(s).body(Map.of("code",c,"message",m));}
}
