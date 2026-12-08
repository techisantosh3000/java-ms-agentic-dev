package com.publicissapient.triage.remediation;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Valid;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.yaml.snakeyaml.Yaml;

/** The controllers of remediation-service and {@code api/openapi/remediation-service.yaml} describe the same API. */
class OpenApiContractTest {

    private static final Path SPEC = Path.of("..", "api", "openapi", "remediation-service.yaml");

    @Test
    void routesAndMethodsAreTheSameOnBothSides() throws Exception {
        assertThat(handlers()).isNotEmpty();
        assertThat(handlers().keySet()).containsExactlyElementsOf(operations().keySet());
    }

    @Test
    void theDocumentedSuccessCodeIsTheOneTheControllerReturns() throws Exception {
        var documented = operations();
        handlers().forEach((route, method) -> {
            var status = AnnotatedElementUtils.findMergedAnnotation(method, ResponseStatus.class);
            var code = status == null ? "200" : String.valueOf(status.code().value());
            assertThat(documented.get(route).keySet().stream().map(String::valueOf).filter(c -> c.startsWith("2")))
                    .as("success codes of %s", route)
                    .containsExactly(code);
        });
    }

    @Test
    void refusalAndValidationCodesAreDocumentedWhereTheControllerCanProduceThem() throws Exception {
        var documented = operations();
        handlers().forEach((route, method) -> {
            var codes = documented.get(route).keySet().stream().map(String::valueOf).toList();
            var rule = AnnotatedElementUtils.findMergedAnnotation(method, PreAuthorize.class);
            assertThat(rule).as("role rule of %s", route).isNotNull();
            // Every user holds VIEWER, so only a stronger role can be refused with 403.
            assertThat(codes.contains("403")).as("403 of %s (%s)", route, rule.value())
                    .isEqualTo(!rule.value().contains("VIEWER"));
            var validated = Arrays.stream(method.getParameters()).anyMatch(p -> p.isAnnotationPresent(Valid.class));
            if (validated) {
                assertThat(codes).as("validated body of %s", route).contains("400");
            }
        });
    }

    /** "VERB /path" to handler method, for every REST controller of the service. */
    private static Map<String, Method> handlers() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        Map<String, Method> found = new TreeMap<>();
        for (var bean : scanner.findCandidateComponents("com.publicissapient.triage.remediation")) {
            var type = ClassUtils.forName(bean.getBeanClassName(), OpenApiContractTest.class.getClassLoader());
            if (type.getProtectionDomain().getCodeSource().getLocation().getPath().contains("test-classes")) {
                continue; // stand-in controllers of other tests are not part of the API
            }
            var base = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
            var prefix = base == null || base.path().length == 0 ? "" : base.path()[0];
            for (var method : type.getDeclaredMethods()) {
                var mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                var suffix = mapping.path().length == 0 ? "" : mapping.path()[0];
                for (var verb : mapping.method()) {
                    found.put(verb.name() + " " + prefix + suffix, method);
                }
            }
        }
        return found;
    }

    /** "VERB /path" to the documented responses of that operation. */
    @SuppressWarnings("unchecked")
    private static Map<String, Map<Object, Object>> operations() throws IOException {
        Map<String, Map<Object, Object>> found = new TreeMap<>();
        try (var reader = Files.newBufferedReader(SPEC, StandardCharsets.UTF_8)) {
            Map<String, Object> document = new Yaml().load(reader);
            ((Map<String, Map<String, Object>>) document.get("paths"))
                    .forEach((path, item) -> item.forEach((verb, value) -> {
                if (verb.matches("get|post|put|patch|delete")) {
                    found.put(verb.toUpperCase(java.util.Locale.ROOT) + " " + path,
                            (Map<Object, Object>) ((Map<String, Object>) value).get("responses"));
                }
            }));
        }
        return found;
    }
}
