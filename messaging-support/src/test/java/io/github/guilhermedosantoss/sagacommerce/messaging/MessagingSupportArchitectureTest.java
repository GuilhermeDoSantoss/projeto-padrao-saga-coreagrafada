package io.github.guilhermedosantoss.sagacommerce.messaging;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Guards decision D4: the shared module stays generic infrastructure with no service knowledge. */
class MessagingSupportArchitectureTest {

    private static final String ROOT = "io.github.guilhermedosantoss.sagacommerce";

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT + ".messaging");

    @Test
    void doesNotDependOnAnyService() {
        noClasses()
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(ROOT + ".orders..", ROOT + ".inventory..", ROOT + ".payments..")
                .because("messaging-support must not know about Orders, Inventory or Payments (D4)")
                .check(classes);
    }

    @Test
    void doesNotContainPersistenceModelsOrWebEndpoints() {
        noClasses()
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("jakarta.persistence..", "org.springframework.web..", "org.springframework.data..")
                .because("entities, repositories and controllers belong to each service, never to the shared module")
                .check(classes);
    }
}
