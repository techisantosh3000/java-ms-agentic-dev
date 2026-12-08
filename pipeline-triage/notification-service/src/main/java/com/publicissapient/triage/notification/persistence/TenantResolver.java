package com.publicissapient.triage.notification.persistence;

import com.publicissapient.triage.common.security.TenantContext;
import java.util.Map;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.boot.autoconfigure.orm.jpa.HibernatePropertiesCustomizer;
import org.springframework.stereotype.Component;

/** Feeds {@code @TenantId}: Hibernate adds the tenant predicate to every entity query and stamps every insert. */
@Component
public class TenantResolver implements CurrentTenantIdentifierResolver<String>, HibernatePropertiesCustomizer {

    /** Matches no row and violates the tenant check constraint, so a missing tenant fails closed. */
    static final String NONE = "__none__";

    @Override
    public String resolveCurrentTenantIdentifier() {
        return TenantContext.current().orElse(NONE);
    }

    @Override
    public boolean validateExistingCurrentSessions() {
        return false;
    }

    @Override
    public boolean isRoot(String tenantId) {
        return TenantContext.SYSTEM.equals(tenantId);
    }

    @Override
    public void customize(Map<String, Object> properties) {
        properties.put(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, this);
    }
}
