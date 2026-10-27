package com.scholarmba.ai.robot.service;

import com.scholarmba.ai.robot.model.GeneratedRobotScenario;
import com.scholarmba.ai.robot.model.PublishedRobotSuite;

/**
 * Technology-neutral storage port for published Robot suites.
 *
 * <p>The suite reference is opaque to callers. Implementations own collision handling,
 * concurrency control and the physical commit protocol; callers never manipulate paths,
 * locks or rename operations.</p>
 */
public interface RobotSuiteStorage {

    PublishedRobotSuite publish(GeneratedRobotScenario generated);

    /** Reuses an existing artifact only when it contains exactly the expected UTF-8 bytes. */
    PublishedRobotSuite publishStable(GeneratedRobotScenario generated);

    /** Read-only integrity check for an opaque artifact reference. */
    boolean matchesPublishedContent(String artifactReference, String expectedContent);
}
