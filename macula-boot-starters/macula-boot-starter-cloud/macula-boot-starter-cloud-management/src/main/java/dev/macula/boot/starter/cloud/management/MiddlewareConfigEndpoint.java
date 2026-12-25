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

package dev.macula.boot.starter.cloud.management;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.boot.actuate.endpoint.web.annotation.WebEndpoint;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 仅供独立管理链上的中间件专用身份读取当前实例生效连接及可选迁移脚本，不接受环境、服务或属性选择器。
 *
 * @author Macula
 * @since 6.1.0
 */
@WebEndpoint(id = MiddlewareConfigEndpoint.ID)
public class MiddlewareConfigEndpoint implements ApplicationListener<ApplicationEvent> {
    static final String ID = "middlewareconfig";
    private static final String ENVIRONMENT_CHANGE = "org.springframework.cloud.context.environment.EnvironmentChangeEvent";
    private static final long NONCE_WINDOW = TimeUnit.SECONDS.toNanos(30);
    private static final int MAX_USED_NONCES = 16384;

    private final ConfigurableEnvironment environment;
    private final Class<?> application;
    private final String bootId = UUID.randomUUID().toString();
    private final AtomicLong generation = new AtomicLong();
    private final Map<String, Long> used = new LinkedHashMap<>();

    /** 仅绑定当前应用的环境，不读取其他服务或未激活的打包配置。 */
    public MiddlewareConfigEndpoint(ConfigurableEnvironment environment) {
        this(environment, null);
    }

    /** 仅从本地应用启动类确定资源根，未指定启动类的自定义端点维持仅连接模式。 */
    public MiddlewareConfigEndpoint(ConfigurableEnvironment environment, @Nullable Class<?> application) {
        this.environment = environment;
        this.application = application;
    }

    /** 按事件全名识别可选的 Spring Cloud 刷新。值经过两次变更后恢复原状也必须使旧确认失效。 */
    @Override
    public void onApplicationEvent(ApplicationEvent event) {
        if (ENVIRONMENT_CHANGE.equals(event.getClass().getName())) {
            generation.incrementAndGet();
        }
    }

    /** 即使应用配置了异步广播器，也在配置刷新线程内更新序号。 */
    @Override
    public boolean supportsAsyncExecution() {
        return false;
    }

    /** 保留原有的直接 Java 调用，普通查询不访问制品。 */
    public WebEndpointResponse<MiddlewareConfigSnapshot> read(@Nullable String nonce) {
        return read(nonce, null);
    }

    /**
     * 仅暴露带参的读取操作，避免 Actuator 无参缓存。使用管理安全链默认的 no-store 响应头。
     *
     * @param nonce 本次请求标识
     * @param migrations 省略时只读连接，list 请求清单，SHA-256 选择单个脚本
     * @return 成功仅返回快照，参数错误返回 400，无法核实实例状态返回 503
     */
    @ReadOperation
    public WebEndpointResponse<MiddlewareConfigSnapshot> read(@Nullable String nonce, @Nullable String migrations) {
        try {
            return new WebEndpointResponse<>(snapshot(nonce, migrations));
        } catch (IllegalArgumentException invalid) {
            return new WebEndpointResponse<>(WebEndpointResponse.STATUS_BAD_REQUEST);
        } catch (IllegalStateException unavailable) {
            return new WebEndpointResponse<>(WebEndpointResponse.STATUS_SERVICE_UNAVAILABLE);
        }
    }

    /**
     * 采集一个修订内的真实连接。治理端须对照本次请求和已核实的服务实例复核响应身份。
     *
     * @param nonce 每次访问实例时生成的随机标识
     * @return 仅供本次操作使用的连接值
     * @throws IllegalArgumentException 请求标识不合法或重复时
     * @throws IllegalStateException 无法确认当前环境或发生并发刷新时
     */
    public MiddlewareConfigSnapshot snapshot(String nonce) {
        return snapshot(nonce, null);
    }

    /** 将脚本和连接绑定到同一进程修订，防止刷新前后的信息混用。 */
    private MiddlewareConfigSnapshot snapshot(String nonce, @Nullable String migrations) {
        consume(nonce);
        if (migrations != null && !MigrationScripts.validSelector(migrations)) {
            throw new IllegalArgumentException("Invalid migration selector");
        }
        try {
            long stamp = generation.get();
            String service = environment.getRequiredProperty("spring.application.name");
            String profile = MiddlewareConfigSnapshot.profile(environment.getActiveProfiles());
            MigrationScripts scripts = null;
            if (migrations != null) {
                if (application == null) {
                    throw new IllegalStateException();
                }
                scripts = MigrationScripts.read(MigrationScripts.source(application), migrations);
            }
            var result = new MiddlewareConfigSnapshot(nonce, service, profile, bootId, stamp,
                EffectiveConnections.read(environment), scripts);
            if (generation.get() != stamp) {
                throw new IllegalStateException();
            }
            return result;
        } catch (RuntimeException failure) {
            // 底层异常可能包含原始连接信息，禁止将其传入异常链和日志。
            throw new IllegalStateException("Middleware configuration is unavailable");
        }
    }

    /** 只保留短期请求标识，不缓存连接值。按插入顺序清理过期项，饱和时拒绝提前驱逐。 */
    private synchronized void consume(String nonce) {
        MiddlewareConfigSnapshot.validateNonce(nonce);
        long now = System.nanoTime();
        var iterator = used.values().iterator();
        while (iterator.hasNext() && now - iterator.next() >= NONCE_WINDOW) {
            iterator.remove();
        }
        if (used.size() >= MAX_USED_NONCES) {
            throw new IllegalStateException("Too many middleware requests");
        }
        if (used.putIfAbsent(nonce, now) != null) {
            throw new IllegalArgumentException("Duplicate middleware nonce");
        }
    }
}
