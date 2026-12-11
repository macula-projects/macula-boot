/*
 * Copyright (c) 2026 Macula
 * macula.dev, China
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.macula.boot.starter.cloud.gateway.bff;

import org.redisson.api.RedissonReactiveClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.server.ServerWebExchange;

import java.net.URI;
import java.time.Clock;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 在启动时为公开入口装配会话服务，复用原有 Redis 和 OAuth 组件。
 *
 * @author Macula
 * @since 5.0.27
 */
final class BffClientRegistry {

    static final String REGISTRATION = BffClientRegistry.class.getName() + ".registration";

    private final Map<URI, BffSessionService> services;

    /** 旧单登记复用 Spring Bean。多登记各自拥有客户端、会话和刷新组件。 */
    BffClientRegistry(BffProperties properties, RedissonReactiveClient redis,
            ObjectProvider<BffSessionService> legacyService) {
        if (properties.clients().isEmpty()) {
            services = Collections.singletonMap(properties.origin(), legacyService.getObject());
            return;
        }
        Map<URI, BffSessionService> entries = new HashMap<URI, BffSessionService>();
        for (BffProperties.Client client : properties.clients().values()) {
            BffProperties scoped = properties.scoped(client);
            RedisBffSessionRepository repository = new RedisBffSessionRepository(redis, scoped);
            BffOAuth2LoginHandlers oauth = new BffOAuth2LoginHandlers(scoped);
            entries.put(scoped.origin(), new BffSessionService(repository, oauth, scoped, Clock.systemUTC()));
        }
        services = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    /** 后续认证只使用入口已经选中的登记，不能从 Cookie 或请求头重新选取。 */
    static BffClientRegistration registration(ServerWebExchange exchange) {
        return exchange.getRequiredAttribute(REGISTRATION);
    }

    /** 获取当前登记专用的会话服务。 */
    BffSessionService service(ServerWebExchange exchange) {
        return services.get(registration(exchange).properties().origin());
    }
}
