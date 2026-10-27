package com.scholarmba.ai.robot.specification;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;

/** Internal typed input for deterministic capability mapping; never accepts Robot source or keywords. */
public record DeterministicScenarioDefinition(String name, List<Step> steps) {
    public DeterministicScenarioDefinition {
        steps = steps == null ? null : Collections.unmodifiableList(new ArrayList<>(steps));
    }

    public record Step(BusinessCapabilityType capability, Map<String, String> parameters) {
        public Step {
            parameters = parameters == null ? null
                    : Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
        }
    }
}
