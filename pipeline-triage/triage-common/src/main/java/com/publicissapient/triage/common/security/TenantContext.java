package com.publicissapient.triage.common.security;

import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/** The tenant of the request or Kafka record being handled on this thread. Empty means: no tenant data. */
public final class TenantContext {

    /** JWT claim set by the identity provider. */
    public static final String CLAIM = "tenant_id";
    /** Kafka record header. */
    public static final String HEADER = "tenantId";
    /** Cross-tenant marker for aggregate metrics only; it can never come from a token or header. */
    public static final String SYSTEM = "__system__";

    private static final Pattern VALID = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");
    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static boolean isValid(String tenant) {
        return tenant != null && VALID.matcher(tenant).matches();
    }

    public static Optional<String> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    /** Binds a tenant; a missing or invalid value leaves the thread without a tenant. */
    public static void set(String tenant) {
        if (isValid(tenant)) {
            CURRENT.set(tenant);
            // Every structured log line of this request or record carries the tenant.
            MDC.put(HEADER, tenant);
        } else {
            clear();
        }
    }

    public static void clear() {
        CURRENT.remove();
        MDC.remove(HEADER);
    }

    /** Runs a cross-tenant aggregate query and restores the previous binding. */
    public static <T> T asSystem(Supplier<T> work) {
        var previous = CURRENT.get();
        CURRENT.set(SYSTEM);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /** Prefixes a cache or object key with the tenant so tenants never share entries. */
    public static String scoped(String key) {
        return current().map(tenant -> tenant + ":" + key).orElse(key);
    }
}
