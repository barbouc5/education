package com.scholarmba.ai.cleanup;

import com.scholarmba.ai.project.security.CurrentActorProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import static com.scholarmba.ai.cleanup.DeletionService.*;

@RestController
@RequestMapping("/api/test-projects/{projectId}")
public class DeletionController {
    private final DeletionService service;
    private final CurrentActorProvider actors;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(DeletionController.class);
    public DeletionController(DeletionService service, CurrentActorProvider actors) { this.service = service; this.actors = actors; }

    @GetMapping("/deletion-options")
    public Options options(@PathVariable UUID projectId, @RequestParam Target type,
                           @RequestParam(required=false) UUID parentId, @RequestParam(required=false) UUID itemId) {
        return service.options(new Key(projectId, type, parentId, itemId));
    }
    /** Non-destructive admissibility includes the same administrative gate as DELETE. */
    @GetMapping("/deletion-eligibility")
    public ResponseEntity<Options> eligibility(@PathVariable UUID projectId, @RequestParam Target type,
                           @RequestParam(required=false) UUID parentId, @RequestParam(required=false) UUID itemId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.options(new Key(projectId, type, parentId, itemId)));
    }
    /** Same dependency checks, with the administrative credential checked by AdminMutationFilter. */
    @GetMapping("/project-deletion-options")
    public ResponseEntity<Options> projectOptions(@PathVariable UUID projectId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.options(new Key(projectId, Target.PROJECT, null, null)));
    }
    @DeleteMapping @ResponseStatus(HttpStatus.NO_CONTENT)
    public void project(@PathVariable UUID projectId, @RequestBody Confirmation request) { remove(new Key(projectId, Target.PROJECT, null, null), request); }
    @DeleteMapping("/scenarios/{scenarioId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void scenario(@PathVariable UUID projectId, @PathVariable UUID scenarioId, @RequestBody Confirmation request) { remove(new Key(projectId, Target.SCENARIO, null, scenarioId), request); }
    @DeleteMapping("/scenarios/{scenarioId}/versions/{versionId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void version(@PathVariable UUID projectId, @PathVariable UUID scenarioId, @PathVariable UUID versionId, @RequestBody Confirmation request) { remove(new Key(projectId, Target.VERSION, scenarioId, versionId), request); }
    // The historical DELETE /keywords/{id} still means deactivation and retains its 200 contract.
    @DeleteMapping("/robot-catalog/keywords/{keywordId}/permanent") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void keyword(@PathVariable UUID projectId, @PathVariable UUID keywordId, @RequestBody Confirmation request) { remove(new Key(projectId, Target.KEYWORD, null, keywordId), request); }
    @DeleteMapping("/robot-catalog/keywords/{keywordId}/arguments/{argumentId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void argument(@PathVariable UUID projectId, @PathVariable UUID keywordId, @PathVariable UUID argumentId, @RequestBody Confirmation request) { remove(new Key(projectId, Target.ARGUMENT, keywordId, argumentId), request); }
    @DeleteMapping("/robot-catalog/configuration") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void catalog(@PathVariable UUID projectId, @RequestBody Confirmation request) { remove(new Key(projectId, Target.CATALOG, null, null), request); }

    private void remove(Key key, Confirmation confirmation) {
        var actor = actors.currentActor();
        service.delete(key, confirmation); // transactional proxy has committed before the log records success
        if (key.type() != Target.SCENARIO && key.type() != Target.VERSION) LOG.info("Business deletion committed: actor={} project={} type={} item={}", actor.id(), key.project(), key.type(), key.item());
    }
}
