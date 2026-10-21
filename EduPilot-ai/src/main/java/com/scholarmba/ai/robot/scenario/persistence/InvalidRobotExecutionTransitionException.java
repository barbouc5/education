package com.scholarmba.ai.robot.scenario.persistence;

public class InvalidRobotExecutionTransitionException extends IllegalStateException {
    public InvalidRobotExecutionTransitionException(RobotExecutionStatus from, RobotExecutionStatus to) {
        super("Transition d'execution Robot invalide : " + from + " -> " + to);
    }
}
