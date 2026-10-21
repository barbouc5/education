package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.robot.execution.model.RobotRunnerTimeoutException;
import com.scholarmba.ai.robot.execution.model.RobotRunnerUnavailableException;
import com.scholarmba.ai.robot.scenario.service.RobotScenarioManagementException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestControllerAdvice(assignableTypes=VersionedRobotExecutionController.class)
public class VersionedRobotExecutionExceptionHandler {
 @ExceptionHandler(RobotScenarioManagementException.class) ResponseEntity<Map<String,String>> domain(RobotScenarioManagementException e){
  int status=e.code().endsWith("NOT_FOUND")?404:e.code().endsWith("INVALID")?400:409;
  return ResponseEntity.status(status).body(Map.of("code",e.code(),"message",e.getMessage()));
 }
 @ExceptionHandler(RobotRunnerTimeoutException.class) ResponseEntity<Map<String,String>> timeout(){return error(504,"RUNNER_TIMEOUT","Runner indisponible dans le délai imparti");}
 @ExceptionHandler(RobotRunnerUnavailableException.class) ResponseEntity<Map<String,String>> runner(){return error(502,"RUNNER_UNAVAILABLE","Runner indisponible");}
 private ResponseEntity<Map<String,String>> error(int s,String c,String m){return ResponseEntity.status(s).body(Map.of("code",c,"message",m));}
}
