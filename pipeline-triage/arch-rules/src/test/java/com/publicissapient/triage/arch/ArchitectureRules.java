package com.publicissapient.triage.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.GeneralCodingRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Architecture rules shared by every module's {@code *ArchitectureTest}.
 *
 * <p>The only allowed exceptions are the entries of {@code ALLOWED}, each with its reason.
 */
public final class ArchitectureRules {

    private static final String BASE = "com.publicissapient.triage.";
    private static final List<String> SERVICES =
            List.of("ingestion", "incident", "diagnosis", "remediation", "notification", "gateway", "bff");
    /** Class that the layering rules let any layer use, with the reason. */
    private static final Map<String, String> ALLOWED = Map.of(
            BASE + "common.web.CorrelationIdFilter",
            "services call its static current() to copy the correlation id from the logging context into outgoing"
                    + " events; no servlet type or request handling is involved");

    private ArchitectureRules() {
    }

    /** The main classes of one service; fails when there are none, so that no rule passes on nothing. */
    public static JavaClasses mainClasses(String service) {
        JavaClasses classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(BASE + service);
        if (classes.isEmpty()) {
            throw new IllegalStateException("no classes imported for " + service);
        }
        return classes;
    }

    public static List<ArchRule> rules(String service) {
        List<ArchRule> rules = new ArrayList<>();
        // Layering: web -> service -> persistence, never the other way round.
        rules.add(layer("web", "persistence"));
        rules.add(layer("service", "web"));
        rules.add(layer("persistence", "web", "service"));
        rules.add(layer("domain", "web", "service"));
        String[] others = SERVICES.stream()
                .filter(other -> !other.equals(service))
                .map(other -> BASE + other + "..")
                .toArray(String[]::new);
        rules.add(noClasses().should().dependOnClassesThat().resideInAnyPackage(others)
                .as("no service uses another service's packages"));
        rules.add(noClasses().that().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat().areAssignableTo("org.springframework.data.repository.Repository")
                .as("controllers do not use repositories").allowEmptyShould(true));
        rules.add(GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS);
        rules.add(GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION);
        // DTOs are not entities: neither a web type nor a record may be mapped to a table.
        rules.add(noClasses().that().resideInAPackage("..web..")
                .should().beAnnotatedWith("jakarta.persistence.Entity")
                .as("web types are not entities").allowEmptyShould(true));
        rules.add(noClasses().that().areAssignableTo(Record.class)
                .should().beAnnotatedWith("jakarta.persistence.Entity")
                .as("records are not entities").allowEmptyShould(true));
        return rules;
    }

    public static void check(String service) {
        JavaClasses classes = mainClasses(service);
        rules(service).forEach(rule -> rule.check(classes));
    }

    private static ArchRule layer(String from, String... to) {
        String[] targets = Stream.of(to).map(name -> ".." + name + "..").toArray(String[]::new);
        return noClasses().that().resideInAPackage(".." + from + "..")
                .and().resideInAPackage(BASE + ".")
                .should().dependOnClassesThat(JavaClass.Predicates.resideInAnyPackage(targets)
                        .and(JavaClass.Predicates.resideInAPackage(BASE + "."))
                        .and(DescribedPredicate.describe(
                                "are not a listed exception", target -> !ALLOWED.containsKey(target.getName()))))
                .as(from + " does not depend on " + String.join(" or ", to))
                .allowEmptyShould(true);
    }
}
