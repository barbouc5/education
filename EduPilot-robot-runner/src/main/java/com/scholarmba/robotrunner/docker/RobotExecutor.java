package com.scholarmba.robotrunner.docker;

import java.nio.file.Path;
import java.util.UUID;

public interface RobotExecutor {

    DockerExecutionResult execute(UUID executionId, String suite, String baseUrl, Path resultDirectory) throws Exception;

    default DockerExecutionResult executeVerified(UUID executionId, String suite, String baseUrl,
                                                  Path resultDirectory, byte[] bundle) throws Exception {
        throw new UnsupportedOperationException("Verified execution is not implemented");
    }
}
