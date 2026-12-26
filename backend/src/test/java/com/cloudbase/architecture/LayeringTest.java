package com.cloudbase.architecture;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/** Controller → service → repository, kept by the build instead of by good intentions. */
class LayeringTest {

    private static final JavaClasses CODE = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.cloudbase");

    @Test
    void controllersOnlyTalkToServices() {
        noClasses().that().resideInAPackage("..controller..")
                .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..portainer..", "..npm..")
                .orShould().beAnnotatedWith(Transactional.class)
                .check(CODE);
    }

    @Test
    void nothingDependsOnControllers() {
        noClasses().that().resideOutsideOfPackage("..controller..")
                .should().dependOnClassesThat().resideInAPackage("..controller..")
                .check(CODE);
    }

    @Test
    void everythingIsWhereItsNameSays() {
        classes().that().areAnnotatedWith(RestController.class).should().resideInAPackage("..controller..").check(CODE);
        classes().that().areAnnotatedWith(Entity.class).should().resideInAPackage("..entity..").check(CODE);
        classes().that().areAssignableTo(Repository.class).should().resideInAPackage("..repository..").check(CODE);
    }

    @Test
    void entitiesAndRepositoriesKnowNothingAboveThem() {
        noClasses().that().resideInAnyPackage("..entity..", "..repository..")
                .should().dependOnClassesThat().resideInAnyPackage("..service..", "..controller..", "..dto..")
                .check(CODE);
    }

    @Test
    void servicePackagesHaveNoCycles() {
        slices().matching("com.cloudbase.service.(*)..").should().beFreeOfCycles().check(CODE);
    }

    @Test
    void dependenciesComeThroughTheConstructor() {
        noFields().should().beAnnotatedWith(Autowired.class).check(CODE);
    }

    /** A Map says nothing about what an endpoint answers, so a renamed field breaks the web app unnoticed. */
    @Test
    void controllersAnswerWithNamedTypes() {
        noMethods().that().areDeclaredInClassesThat().areAnnotatedWith(RestController.class)
                .should().haveRawReturnType(Map.class)
                .check(CODE);
    }
}
