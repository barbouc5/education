package com.scholarmba.ai.robot.scenario.execution;

import com.scholarmba.ai.robot.scenario.persistence.StoredRobotExecution;
import java.util.List;

public record RobotExecutionHistoryPage(List<StoredRobotExecution> content, int page, int size,
                                        long totalElements, String sort) { }
