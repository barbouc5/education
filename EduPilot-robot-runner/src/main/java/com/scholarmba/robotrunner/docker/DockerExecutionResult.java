package com.scholarmba.robotrunner.docker;

public record DockerExecutionResult(Integer exitCode, boolean timedOut, String logs) {
}
