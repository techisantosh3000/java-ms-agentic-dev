package com.publicissapient.triage.gateway.config;

import java.net.InetSocketAddress;
import java.security.Principal;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

/** Rate-limit key: the authenticated principal name, falling back to the client IP. */
@Configuration
public class KeyResolverConfig {

    @Bean
    public KeyResolver principalKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(Principal::getName)
                .filter(name -> !name.isBlank())
                .switchIfEmpty(Mono.fromSupplier(() -> {
                    InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
                    if (remote != null && remote.getAddress() != null) {
                        return remote.getAddress().getHostAddress();
                    }
                    return "anonymous";
                }));
    }
}
