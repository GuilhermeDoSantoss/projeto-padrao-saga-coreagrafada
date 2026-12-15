package io.github.guilhermedosantoss.sagacommerce.orders;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Dependency rules of ADR-002 (the layers are populated since Phase 2, so empty subjects fail). */
class HexagonalArchitectureTest {

    private static final String BASE = "io.github.guilhermedosantoss.sagacommerce.orders";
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
    void webAdaptersReachPersistenceOnlyThroughUseCases() {
        noClasses()
                .that()
                .resideInAPackage(BASE + ".infrastructure.web..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        BASE + ".infrastructure.persistence..",
                        BASE + ".infrastructure.messaging..",
                        "jakarta.persistence..",
                        "org.springframework.jdbc..")
                .check(classes);
    }

    /** D1 (review B): the Kafka consumers are inbound adapters too and were not covered by any rule. */
    @Test
    void messagingAdaptersReachPersistenceOnlyThroughUseCases() {
        noClasses()
                .that()
                .resideInAPackage(BASE + ".infrastructure.messaging..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        BASE + ".infrastructure.persistence..",
                        BASE + ".infrastructure.web..",
                        "jakarta.persistence..",
                        "org.springframework.jdbc..")
                .because("a listener decodes the event and calls a use case; the decision and the write are there")
                .check(classes);
    }
}
