package com.publicissapient.triage.common.arch;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.publicissapient.triage.arch.ArchitectureRules;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.library.GeneralCodingRules;
import org.junit.jupiter.api.Test;

class CommonArchitectureTest {

    @Test
    void followsTheCodingRules() {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.publicissapient.triage.common");
        GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS.check(classes);
        GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION.check(classes);
    }

    @Test
    void aBrokenRuleFails() {
        JavaClasses broken = new ClassFileImporter().importClasses(PrintsToStandardOut.class);

        assertThatThrownBy(() -> ArchitectureRules.rules("incident").forEach(rule -> rule.check(broken)))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void importingNothingIsAnError() {
        assertThatThrownBy(() -> ArchitectureRules.mainClasses("absent")).isInstanceOf(IllegalStateException.class);
    }

    static final class PrintsToStandardOut {
        void print() {
            System.out.println("breaks the standard streams rule");
        }
    }
}
