
package com.scholarmba.service;

import org.springframework.stereotype.Service;
import java.util.Map;

@Service
public class AnalyticsService {

    public Map<String, Object> dashboard() {
        return Map.of(
            "students", 120,
            "average", 15.8,
            "generatedReports", 340,
            "atRisk", 12
        );
    }
}
