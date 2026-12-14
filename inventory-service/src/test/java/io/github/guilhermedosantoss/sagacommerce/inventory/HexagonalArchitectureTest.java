package io.github.guilhermedosantoss.sagacommerce.inventory;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Dependency rules of ADR-002. Every layer has classes since Phase 3, so an empty subject now fails the rule
 * instead of passing silently (PEND-F1-02).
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
                .check(classes);
    }

    @Test
    void adaptersDoNotCallEachOther() {
        noClasses()
                .that()
                .resideInAnyPackage(BASE + ".infrastructure.web..", BASE + ".infrastructure.messaging..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(BASE + ".infrastructure.persistence..")
                .because("inbound adapters reach persistence only through use cases and ports")
                .check(classes);
    }

    @Test
    void useCasesDoNotDependOnFrameworkStereotypes() {
        noClasses()
                .that()
                .resideInAPackage(BASE + ".application..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("org.springframework.stereotype..", "org.springframework.beans..")
                .because("use cases are plain classes wired in infrastructure.config (ADR-002)")
                .check(classes);
    }
}
