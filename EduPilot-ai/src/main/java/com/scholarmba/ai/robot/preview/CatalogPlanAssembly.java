package com.scholarmba.ai.robot.preview;

import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.model.RobotPlan;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import com.scholarmba.ai.robot.specification.*;
import java.util.*;

/** Human selected V4 instructions, independently of the closed natural-language capability mapper. */
public final class CatalogPlanAssembly {
    public static final String REGISTRY = "V4_CATALOG_SELECTION_1";
    public static final String RULESET = "HUMAN_VALIDATED_CATALOG_1";
    private CatalogPlanAssembly() { }
    public static DeterministicPreviewSemanticValidator.ValidatedPlan assemble(RobotPlan plan, ProjectRobotCatalogSnapshot catalog) {
        new RobotPlanValidator().validate(plan, catalog);
        var resolved = new ArrayList<BusinessToRobotMappingService.ResolvedStep>();
        var traces = new ArrayList<RobotPlanStepTrace>();
        for (int i=0;i<plan.steps().size();i++) {
            var step=plan.steps().get(i);
            var keyword=catalog.keywords().stream().filter(k->k.name().equals(step.keyword())).findFirst().orElseThrow();
            String rule="HUMAN_V4:"+keyword.id();
            resolved.add(new BusinessToRobotMappingService.ResolvedStep(i,step.keyword(),step.arguments(),rule));
            traces.add(new RobotPlanStepTrace(i,i,null,step.keyword(),rule,List.of()));
        }
        var mapping=new DeterministicRobotMapping(plan.name(),catalog.projectId(),catalog.configurationVersion(),REGISTRY,RULESET,List.of(),resolved,traces);
        var assembly=new RobotPlanAssemblyResult(RobotPlanAssemblyStatus.ASSEMBLED,plan,catalog.projectId(),catalog.configurationVersion(),REGISTRY,RULESET,traces,List.of());
        return new DeterministicPreviewSemanticValidator.ValidatedPlan(mapping,assembly);
    }
}
