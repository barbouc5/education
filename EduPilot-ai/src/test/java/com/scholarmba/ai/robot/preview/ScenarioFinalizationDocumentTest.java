package com.scholarmba.ai.robot.preview;

import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.catalog.project.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static com.scholarmba.ai.robot.preview.ScenarioFinalizationService.*;

class ScenarioFinalizationDocumentTest {
    Step step(String state) {return new Step(UUID.randomUUID(),"Vérifier le titre",UUID.randomUUID(),List.of("Eleves | Scholar MBA"),"MANUAL",state);}
    Step confirmedStep(String state) {return new Step(UUID.randomUUID(),"Vérifier le titre",UUID.randomUUID(),List.of("Eleves | Scholar MBA"),"MANUAL",state,true);}
    Document doc(List<Step> steps) {return new Document("Afficher les élèves","Ouvrir la page des élèves et vérifier son titre",steps);}
    ProjectRobotCatalogSnapshot catalog(UUID keywordId) {
        UUID project=UUID.randomUUID(),resource=UUID.randomUUID();
        return new ProjectRobotCatalogSnapshot(project,1,new ProjectRobotProfile(project,"1","Setup","Teardown",true,true),List.of(),
                List.of(new ProjectRobotKeyword(keywordId,resource,"Verifier le titre de page","verifierletitre",null,1,
                        List.of(new ProjectRobotKeywordArgument(UUID.randomUUID(),0,"titre","TEXT",120,true,List.of())))));
    }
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
    @Test void legacyJsonWithoutBusinessConfirmationIsReadAsNotConfirmed() {
        var json="""
                {"id":"11111111-1111-1111-1111-111111111111","description":"Vérifier le titre","keywordId":null,"arguments":[],"origin":"AI","state":"UNRESOLVED"}
                """;
        var decoded=new PreviewCodec(new ObjectMapper()).decode(json,Step.class);
        assertThat(decoded.businessConfirmed()).isFalse();
        assertThat(new PreviewCodec(new ObjectMapper()).encode(decoded)).contains("\"businessConfirmed\":false");
    }
    @Test void businessConfirmationCanExistBeforeAnyTechnicalAssociation() {
        var unresolved=new Step(UUID.randomUUID(),"Vérifier le titre",null,List.of(),"MANUAL","UNRESOLVED",true);
        assertThatCode(()->checkBindings(doc(List.of(unresolved)),catalog(UUID.randomUUID()),false)).doesNotThrowAnyException();
        assertThatThrownBy(()->checkBindings(doc(List.of(unresolved)),catalog(UUID.randomUUID()),true))
                .hasMessage("STEP_1_UNRESOLVED");
    }
    @Test void technicallyResolvedStepWithoutBusinessConfirmationCannotCompile() {
        var id=UUID.randomUUID();var snapshot=catalog(id);
        var resolved=new Step(UUID.randomUUID(),"Vérifier le titre",id,List.of("cours"),"MANUAL","VALIDATED",false);
        assertThatCode(()->checkBindings(doc(List.of(resolved)),snapshot,false)).doesNotThrowAnyException();
        assertThatThrownBy(()->checkBindings(doc(List.of(resolved)),snapshot,true))
                .hasMessage("STEP_1_BUSINESS_CONFIRMATION_REQUIRED");
    }
    @Test void fullyConfirmedAndTechnicallyValidatedStepCanCompileDeterministically() {
        var id=UUID.randomUUID();var resolved=new Step(UUID.randomUUID(),"Vérifier le titre",id,List.of("cours"),"MANUAL","VALIDATED",true);
        assertThat(checkBindings(doc(List.of(resolved)),catalog(id),true).steps()).hasSize(1);
    }
    @Test void backendAutomaticallyValidatesOnlyV4CompatibleBindingsAndPreservesIncompleteWork() {
        var id=UUID.randomUUID();
        var valid=new Step(UUID.randomUUID(),"Titre",id,List.of("cours"),"MANUAL","UNRESOLVED",true);
        var invalid=new Step(UUID.randomUUID(),"Titre incomplet",id,List.of(),"MANUAL","UNRESOLVED",false);
        var unresolved=new Step(UUID.randomUUID(),"Autre étape",null,List.of(),"MANUAL","UNRESOLVED",true);

        var checked=validateTechnicalBindings(doc(List.of(valid,invalid,unresolved)),catalog(id));

        assertThat(checked.steps()).extracting(Step::state).containsExactly("VALIDATED","UNRESOLVED","UNRESOLVED");
        assertThat(checked.steps().get(1).keywordId()).isEqualTo(id);
        assertThat(checked.steps().get(1).arguments()).isEmpty();
        assertThat(checked.steps().get(0).businessConfirmed()).isTrue();
        assertThat(checked.steps().get(1).businessConfirmed()).isFalse();
    }
    @Test void editingBindingRequiresTechnicalRevalidationButKeepsUnchangedBusinessMeaning() {
        var before=confirmedStep("VALIDATED");var old=doc(List.of(before));
        var changed=new Step(before.id(),before.description(),before.keywordId(),List.of("cours"),"MANUAL","VALIDATED",true);
        var result=normalize(doc(List.of(changed)),old).steps().getFirst();
        assertThat(result.state()).isEqualTo("UNRESOLVED");
        assertThat(result.businessConfirmed()).isTrue();
    }
    @Test void nonexistentKeywordAndMissingRequiredArgumentsFailTechnicalValidation() {
        var id=UUID.randomUUID();var snapshot=catalog(id);
        var foreign=new Step(UUID.randomUUID(),"Vérifier le titre",UUID.randomUUID(),List.of("cours"),"MANUAL","VALIDATED",true);
        assertThatThrownBy(()->checkBindings(doc(List.of(foreign)),snapshot,true))
                .hasMessage("FINALIZATION_KEYWORD_NOT_AUTHORIZED");
        var missing=new Step(UUID.randomUUID(),"Vérifier le titre",id,List.of(),"MANUAL","VALIDATED",true);
        assertThatThrownBy(()->checkBindings(doc(List.of(missing)),snapshot,true))
                .hasMessage("STEP_1_ARGUMENTS_INVALID");
    }
    @Test void descriptionChangeRequiresNewValidationOfLockedMappings() {
        var s=confirmedStep("VALIDATED");var old=doc(List.of(s));
        var reset=new Step(s.id(),s.description(),s.keywordId(),s.arguments(),s.origin(),s.state(),false);
        var result=normalize(new Document(old.name(),"Autre intention métier à confirmer",List.of(reset)),old);
        assertThat(result.steps().get(0).state()).isEqualTo("REVALIDATION_REQUIRED");
        assertThat(result.steps().get(0).businessConfirmed()).isFalse();
        assertThat(result.steps().get(0).arguments()).containsExactly("Eleves | Scholar MBA");
    }
    @Test void claimedAiOriginOnChangedContentIsNeverTrusted() {
        var s=step("VALIDATED");var old=doc(List.of(s));
        var changed=new Step(s.id(),s.description(),s.keywordId(),List.of("Nouveau titre"),"AI","UNRESOLVED");
        assertThat(normalize(doc(List.of(changed)),old).steps().get(0).origin()).isEqualTo("MANUAL");
    }
    @Test void targetedAndWholeProposalsPreserveValidatedManualContent() {
        var locked=step("VALIDATED");var source=step("UNRESOLVED");
        var missing=new Step(source.id(),source.description(),source.keywordId(),source.arguments(),"AI",source.state(),false);
        var proposal=step("UNRESOLVED");
        for(var mode:List.of("ALL","MISSING")) {
            var result=merge(doc(List.of(locked,missing)),"ALL".equals(mode)?List.of(step("UNRESOLVED"),proposal):List.of(proposal),mode);
            assertThat(result.steps().get(0)).isEqualTo(locked);
            assertThat(result.steps().get(1).id()).isEqualTo(missing.id());
            assertThat(result.steps().get(1).keywordId()).isEqualTo(proposal.keywordId());
            assertThat(result.steps().get(1).state()).isEqualTo("UNRESOLVED");
        }
    }
    @Test void proposalsPreserveManualIncompleteCorrectionsAndTargetOnlyUnresolvedAiSteps() {
        var manual=new Step(UUID.randomUUID(),"Correction du BA",null,List.of(),"MANUAL","UNRESOLVED",true);
        var ai=new Step(UUID.randomUUID(),"Étape proposée par IA",null,List.of(),"AI","UNRESOLVED",false);
        var proposal=step("UNRESOLVED");
        var document=doc(List.of(manual,ai));

        var targeted=merge(document,List.of(proposal),"MISSING");
        var whole=merge(document,List.of(step("UNRESOLVED"),proposal),"ALL");

        assertThat(targeted.steps().get(0)).isEqualTo(manual);
        assertThat(targeted.steps().get(1).id()).isEqualTo(ai.id());
        assertThat(targeted.steps().get(1).keywordId()).isEqualTo(proposal.keywordId());
        assertThat(whole.steps().get(0)).isEqualTo(manual);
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
