package com.scholarmba.ai.robot.preview;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static com.scholarmba.ai.robot.preview.ScenarioFinalizationService.*;

class ScenarioFinalizationDocumentTest {
    Step step(String state) {return new Step(UUID.randomUUID(),"Vérifier le titre",UUID.randomUUID(),List.of("Eleves | Scholar MBA"),"MANUAL",state);}
    Document doc(List<Step> steps) {return new Document("Afficher les élèves","Ouvrir la page des élèves et vérifier son titre",steps);}
    @Test void incompleteAndEmptyDraftsAreValidWorkingDocuments() {
        assertThatCode(()->check(doc(List.of()))).doesNotThrowAnyException();
        assertThatCode(()->check(doc(List.of(new Step(UUID.randomUUID(),"Intention non résolue",null,List.of(),"AI","UNRESOLVED"))))).doesNotThrowAnyException();
    }
    @Test void duplicateStepIdsAreRejected() {
        var s=step("VALIDATED");assertThatThrownBy(()->check(doc(List.of(s,s)))).isInstanceOf(PreviewException.class);
    }
    @Test void emptyBusinessDescriptionIsRejected() {
        assertThatThrownBy(()->check(new Document("Nom","",List.of()))).isInstanceOf(PreviewException.class);
    }
    @Test void descriptionChangeRequiresNewValidationOfLockedMappings() {
        var s=step("VALIDATED");var old=doc(List.of(s));
        var result=normalize(new Document(old.name(),"Autre intention métier à confirmer",old.steps()),old);
        assertThat(result.steps().get(0).state()).isEqualTo("REVALIDATION_REQUIRED");
        assertThat(result.steps().get(0).arguments()).containsExactly("Eleves | Scholar MBA");
    }
    @Test void claimedAiOriginOnChangedContentIsNeverTrusted() {
        var s=step("VALIDATED");var old=doc(List.of(s));
        var changed=new Step(s.id(),s.description(),s.keywordId(),List.of("Nouveau titre"),"AI","UNRESOLVED");
        assertThat(normalize(doc(List.of(changed)),old).steps().get(0).origin()).isEqualTo("MANUAL");
    }
    @Test void targetedAndWholeProposalsPreserveValidatedManualContent() {
        var locked=step("VALIDATED");var missing=step("UNRESOLVED");var proposal=step("UNRESOLVED");
        for(var mode:List.of("ALL","MISSING")) {
            var result=merge(doc(List.of(locked,missing)),"ALL".equals(mode)?List.of(step("UNRESOLVED"),proposal):List.of(proposal),mode);
            assertThat(result.steps().get(0)).isEqualTo(locked);
            assertThat(result.steps().get(1).id()).isEqualTo(missing.id());
            assertThat(result.steps().get(1).keywordId()).isEqualTo(proposal.keywordId());
            assertThat(result.steps().get(1).state()).isEqualTo("UNRESOLVED");
        }
    }
    @Test void targetedProposalCannotAppendExtraInstructionsOrRemoveUnresolvedSlots() {
        var a=step("UNRESOLVED");var b=step("UNRESOLVED");
        assertThat(merge(doc(List.of(a)),List.of(a,b),"MISSING").steps()).hasSize(1);
        assertThat(merge(doc(List.of(a,b)),List.of(),"MISSING").steps()).containsExactly(a,b);
    }
    @Test void wholeProposalMayAddStepsButNeverValidatesThem() {
        var result=merge(doc(List.of()),List.of(step("UNRESOLVED")),"ALL");
        assertThat(result.steps()).hasSize(1);assertThat(result.steps().get(0).state()).isEqualTo("UNRESOLVED");
    }
    @Test void unsupportedValidationStatesAndOversizedArgumentsAreRejected() {
        var s=step("PUBLISHED");assertThatThrownBy(()->check(doc(List.of(s)))).isInstanceOf(PreviewException.class);
        var invalid=new Step(s.id(),s.description(),null,List.of("x".repeat(201)),"AI","UNRESOLVED");
        assertThatThrownBy(()->check(doc(List.of(invalid)))).isInstanceOf(PreviewException.class);
    }
}
