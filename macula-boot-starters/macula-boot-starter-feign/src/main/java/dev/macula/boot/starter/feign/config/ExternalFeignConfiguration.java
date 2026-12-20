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

package dev.macula.boot.starter.feign.config;

import dev.macula.boot.starter.feign.external.ExternalFeignClient;
import dev.macula.boot.starter.feign.external.ExternalFeignException;
import dev.macula.boot.starter.feign.external.ExternalOperation;
import feign.Feign;
import feign.InvocationHandlerFactory;
import feign.Logger;
import feign.Retryer;
import feign.Target;
import feign.codec.Encoder;
import okhttp3.OkHttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.cloud.openfeign.clientconfig.FeignClientConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Scope;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 仅通过第三方接口的 FeignClient.configuration 注册，不能作为全局配置扫描。
 * 保留 Spring 契约与编解码，隔离内部认证、诊断和重试策略。
 *
 * @author Rain
 * @since 6.1.0
 */
public class ExternalFeignConfiguration {

    /**
     * 固定操作的可选保护策略，不依赖具体治理平台。
     *
     * @since 6.1.0
     */
    @FunctionalInterface
    public interface Protection {
        /** 仅传递操作名与一次调用，不暴露请求参数。 */
        Object invoke(String operation, Call call) throws Throwable;
    }

    /**
     * 已绑定参数的单次请求。
     *
     * @since 6.1.0
     */
    @FunctionalInterface
    public interface Call {
        /** 交给 Feign 编码、发送和解码。 */
        Object execute() throws Throwable;
    }

    /** 阻断父上下文中的 JWT、灰度头与默认错误解码器。 */
    @Bean
    public FeignClientConfigurer externalFeignConfigurer() {
        return new FeignClientConfigurer() {
            /** 第三方不能继承内部调用身份。 */
            @Override
            public boolean inheritParentConfiguration() {
                return false;
            }
        };
    }

    /** 为当前客户端创建独立传输，保留专用传输替换入口以供测试。 */
    @Bean
    @ConditionalOnMissingBean(ExternalFeignClient.class)
    public ExternalFeignClient externalFeignClient(ObjectProvider<ExternalFeignException.Diagnostics> diagnostics) {
        return new ExternalFeignClient(new OkHttpClient(), diagnostics.getIfAvailable(() -> (name, body) -> ""));
    }

    /** 在所有父级 Builder 定制动作之后，仅复制契约和编解码器，拒绝内部拦截器进入外部调用。 */
    @Bean
    @Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
    public Feign.Builder externalFeignBuilder(ExternalFeignClient external, ObjectProvider<Protection> protections) {
        var protection = protections.getIfAvailable(() -> (name, call) -> call.execute());
        return new Feign.Builder() {
            /** 所有外部请求使用专用传输和安全失败边界。 */
            @Override
            public <T> T target(Target<T> target) {
                return Feign.builder().contract(contract).encoder(externalEncoder(encoder)).decoder(decoder)
                    .retryer(Retryer.NEVER_RETRY).logLevel(Logger.Level.NONE).client(external)
                    .invocationHandlerFactory(handlers(protection)).target(target);
            }
        };
    }

    /**
     * SpringEncoder 在 DEBUG 下会调用请求体的 toString。厂商 JSON 和表单仍由原编码器处理，
     * 只隐藏日志中的 Map 文本。原始字符串直接作为 UTF-8 正文传输。
     */
    private Encoder externalEncoder(Encoder encoder) {
        return (body, type, template) -> {
            if (body instanceof String text) {
                template.body(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
            } else if (body instanceof Map<?, ?> fields) {
                encoder.encode(new LinkedHashMap<Object, Object>(fields) {
                    /** 避免把授权码、密钥写入 SpringEncoder 调试日志。 */
                    @Override
                    public String toString() {
                        return "[redacted]";
                    }
                }, type, template);
            } else {
                encoder.encode(body, type, template);
            }
        };
    }

    /** 仅包装已注明固定操作名的接口方法，不改变对象方法与默认方法语义。 */
    private InvocationHandlerFactory handlers(Protection protection) {
        return (target, dispatch) -> {
            var guarded = new HashMap<>(dispatch);
            dispatch.forEach((method, handler) -> {
                if (!method.isDefault()) {
                    var operation = method.getAnnotation(ExternalOperation.class);
                    if (operation == null || !ExternalFeignClient.validOperation(operation.value())) {
                        throw new IllegalArgumentException("Missing or invalid external operation");
                    }
                    guarded.put(method, args -> invoke(protection, operation.value(), () -> handler.invoke(args)));
                }
            });
            return new InvocationHandlerFactory.Default().create(target, guarded);
        };
    }

    /** 即使没有治理组件，也不向上保留包含 URL、请求对象或供应商原文的异常。 */
    private Object invoke(Protection protection, String operation, Call call) throws Throwable {
        try {
            return protection.invoke(operation, call);
        } catch (ExternalFeignException failure) {
            throw failure;
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new ExternalFeignException(Thread.currentThread().isInterrupted()
                ? ExternalFeignException.Reason.INTERRUPTED : ExternalFeignException.Reason.UNAVAILABLE);
        }
    }
}
