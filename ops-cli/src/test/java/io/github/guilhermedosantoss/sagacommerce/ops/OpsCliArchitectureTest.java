package io.github.guilhermedosantoss.sagacommerce.ops;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * D1 (review B): the operations tool had no architecture rule. ADR-017 makes a replay a republication to the
 * original topic, so the event goes again through the consumer's Inbox and use case; the tool must never reach a
 * service's database or code, where it could change state without those guards.
 */
class OpsCliArchitectureTest {

    private static final String BASE = "io.github.guilhermedosantoss.sagacommerce.ops";

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(BASE);

    @Test
    void theToolTalksOnlyToKafka() {
        classes()
                .that()
                .resideInAPackage(BASE + "..")
                .should()
                .onlyDependOnClassesThat()
                .resideInAnyPackage(BASE + "..", "java..", "org.apache.kafka..", "tools.jackson..", "org.slf4j..")
                .because("a replay goes back through the topic, the Inbox and the use case (ADR-017)")
                .check(classes);
    }

    @Test
    void theToolNeverOpensADatabaseConnection() {
        noClasses()
                .that()
                .resideInAPackage(BASE + "..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("java.sql..", "javax.sql..")
                .check(classes);
    }
}
