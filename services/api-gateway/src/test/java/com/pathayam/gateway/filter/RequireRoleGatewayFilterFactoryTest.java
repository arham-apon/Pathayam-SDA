package com.pathayam.gateway.filter;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

class RequireRoleGatewayFilterFactoryTest {

    private final RequireRoleGatewayFilterFactory factory = new RequireRoleGatewayFilterFactory();

    private GatewayFilter driverRouteFilter() {
        RequireRoleGatewayFilterFactory.Config config = new RequireRoleGatewayFilterFactory.Config();
        config.setRoles(List.of("DRIVER"));
        return factory.apply(config);
    }

    private MockServerWebExchange exchangeWithRoles(List<String> roles) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/drivers/**").build());
        if (roles != null) {
            exchange.getAttributes().put(GatewayAttributes.USER_ROLES, roles);
        }
        return exchange;
    }

    @Test
    void riderOnlyTokenOnDriverRouteReturns403() {
        GatewayFilter g = driverRouteFilter();
        Throwable t = catchThrowable(() ->
                g.filter(exchangeWithRoles(List.of("RIDER")), ex -> Mono.empty()).block());
        assertThat(t).isInstanceOf(ResponseStatusException.class);
        assertThat(((ResponseStatusException) t).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void dualRoleTokenOnDriverRoutePasses() {
        GatewayFilter g = driverRouteFilter();
        AtomicBoolean reached = new AtomicBoolean();
        MockServerWebExchange exchange = exchangeWithRoles(List.of("RIDER", "DRIVER"));
        g.filter(exchange, ex -> {
            reached.set(true);
            return Mono.empty();
        }).block();
        assertThat(reached).isTrue();
    }

    @Test
    void noRolesReturns403() {
        GatewayFilter g = driverRouteFilter();
        Throwable t = catchThrowable(() ->
                g.filter(exchangeWithRoles(null), ex -> Mono.empty()).block());
        assertThat(t).isInstanceOf(ResponseStatusException.class);
        assertThat(((ResponseStatusException) t).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void publicPathIsBypassed() {
        GatewayFilter g = driverRouteFilter();
        MockServerWebExchange exchange = exchangeWithRoles(null);
        exchange.getAttributes().put(GatewayAttributes.PUBLIC_PATH, true);
        AtomicBoolean reached = new AtomicBoolean();
        g.filter(exchange, ex -> {
            reached.set(true);
            return Mono.empty();
        }).block();
        assertThat(reached).isTrue();
    }
}
