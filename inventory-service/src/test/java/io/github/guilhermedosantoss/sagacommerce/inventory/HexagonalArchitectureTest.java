package io.github.guilhermedosantoss.sagacommerce.inventory;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Dependency rules of ADR-002. The layers are still empty in Phase 1, so the rules allow an empty
 * subject; they start biting as soon as Phase 2 adds classes.
 */
class HexagonalArchitectureTest {

    private static final String BASE = "io.github.guilhermedosantoss.sagacommerce.inventory";
    private static final String MESSAGING = "io.github.guilhermedosantoss.sagacommerce.messaging..";

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE);

    @Test
    void domainDependsOnlyOnTheJdk() {
        classes()
                .that()
                .resideInAPackage(BASE + ".domain..")
                .should()
                .onlyDependOnClassesThat()
                .resideInAnyPackage("java..", BASE + ".domain..")
                .because("the domain is plain Java: no Spring, JPA, Jackson or Kafka")
                .allowEmptyShould(true)
                .check(classes);
    }

    @Test
    void applicationUsesOnlyDomainJdkAndTransactionalAnnotation() {
        classes()
                .that()
                .resideInAPackage(BASE + ".application..")
                .should()
                .onlyDependOnClassesThat()
                .resideInAnyPackage(
                        "java..",
                        BASE + ".domain..",
                        BASE + ".application..",
                        "org.springframework.transaction.annotation..")
                .because("@Transactional is the only framework concession in the application layer")
                .allowEmptyShould(true)
                .check(classes);
    }

    @Test
    void innerLayersDoNotDependOnInfrastructureOrSharedMessaging() {
        noClasses()
                .that()
                .resideInAnyPackage(BASE + ".domain..", BASE + ".application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(BASE + ".infrastructure..", MESSAGING)
                .allowEmptyShould(true)
                .check(classes);
    }
}
