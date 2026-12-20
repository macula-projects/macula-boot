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

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.hook.ConsumeMessageContext;
import org.apache.rocketmq.client.hook.ConsumeMessageHook;
import org.apache.rocketmq.client.hook.SendMessageContext;
import org.apache.rocketmq.client.hook.SendMessageHook;
import org.apache.rocketmq.client.impl.CommunicationMode;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 在 RocketMQ 客户端已有回调链末尾观察发送尝试和消费结果，不接管监听器或业务回调。
 *
 * @author Macula
 * @since 6.1.0
 */
final class RocketMqDependencyCollector implements BeanPostProcessor {

    private static final String SEND = "ROCKETMQ_SEND";
    private static final String CONSUME = "ROCKETMQ_CONSUME";
    private final ObjectProvider<DependencyRegistry> registries;
    private final Set<Object> installed = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /** 延迟到实际客户端初始化时获取计量器。 */
    RocketMqDependencyCollector(ObjectProvider<DependencyRegistry> registries) {
        this.registries = registries;
    }

    /** 容器在初始化期间才创建消费者，模板和显式注册的客户端可能共用同一实例。 */
    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        try {
            if (bean instanceof DefaultMQProducer producer) {
                observeSender(producer, beanName);
            } else if (bean instanceof RocketMQTemplate template) {
                observeSender(template.getProducer(), beanName);
            } else if (bean instanceof DefaultMQPushConsumer consumer) {
                observeConsumer(consumer, beanName);
            } else if (bean instanceof DefaultRocketMQListenerContainer container) {
                observeConsumer(container.getConsumer(), beanName);
            }
        } catch (RuntimeException ignored) {
            // 回调不可用时保留原客户端，不能阻止消息发送和消费。
        }
        return bean;
    }

    /** 当前 SDK 仅在底层生产者提供注册入口。同一实例只追加一次，不替换应用钩子。 */
    @SuppressWarnings("deprecation")
    private void observeSender(DefaultMQProducer producer, String alias) {
        if (producer != null && DependencyRegistry.validName(alias)) {
            var client = producer.getDefaultMQProducerImpl();
            if (installed.add(client)) {
                client.registerSendMessageHook(new MetricsHook(registries.getObject(), SEND, alias));
            }
        }
    }

    /** 按实际消费者去重，不为灰度代理、容器和直接 Bean 重复计量。 */
    private void observeConsumer(DefaultMQPushConsumer consumer, String alias) {
        if (consumer != null && DependencyRegistry.validName(alias) && installed.add(consumer)) {
            consumer.registerConsumeMessageHook(new MetricsHook(registries.getObject(), CONSUME, alias));
        }
    }

    /**
     * 没有 RocketMQ 时避免加载客户端和 Spring 适配器类型。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({DefaultMQProducer.class, DefaultMQPushConsumer.class, RocketMQTemplate.class,
        DefaultRocketMQListenerContainer.class})
    static class Registration {
        /** 与业务 Bean 解耦，在客户端及容器启动前注册处理器。 */
        @Bean
        @ConditionalOnMissingBean
        static RocketMqDependencyCollector rocketMqDependencyCollector(ObjectProvider<DependencyRegistry> registries) {
            return new RocketMqDependencyCollector(registries);
        }
    }

    /**
     * 按回调上下文配对起止时间。弱键避免异常中断后持有消息，不占用用户的追踪字段。
     *
     * @since 6.1.0
     */
    private static final class MetricsHook implements SendMessageHook, ConsumeMessageHook {
        private final DependencyRegistry registry;
        private final String kind;
        private final String alias;
        private final Map<Object, Attempt> started = Collections.synchronizedMap(new WeakHashMap<>());

        /**
         * 只保留单调时钟和重投条数，不保留消息对象或消息标识。
         *
         * @since 6.1.0
         */
        private record Attempt(long start, Integer redeliveries) {
        }

        /** 只声明已安装的逻辑客户端，不读取消息主题、消费组或地址作为标签。 */
        private MetricsHook(DependencyRegistry registry, String kind, String alias) {
            this.registry = registry;
            this.kind = kind;
            this.alias = alias;
            registry.declare(kind, alias, "", "CONFIGURED");
        }

        /** 返回固定的非业务标识。 */
        @Override
        public String hookName() {
            return "MaculaDependencyMetrics";
        }

        /** 每次独立发送尝试以 SDK 生成的新上下文为界。 */
        @Override
        public void sendMessageBefore(SendMessageContext context) {
            started.put(context, new Attempt(System.nanoTime(), null));
        }

        /** 异步提交和最终应答可能各触发一次回调，只计有结果或异常的终态。 */
        @Override
        public void sendMessageAfter(SendMessageContext context) {
            var result = context.getSendResult();
            boolean failed = context.getException() != null;
            if (!failed && result == null && context.getCommunicationMode() != CommunicationMode.ONEWAY) {
                return;
            }
            finish(context, failed || (result != null && result.getSendStatus() != SendStatus.SEND_OK));
        }

        /** 开始一次实际消费回调，重投会产生新的上下文。 */
        @Override
        public void consumeMessageBefore(ConsumeMessageContext context) {
            Integer redeliveries = null;
            try {
                var messages = context.getMsgList();
                if (messages != null && !messages.isEmpty()) {
                    // 消费结束后客户端可能修改重试次数。只数本次已重投的条数，不能累加历史次数。
                    int count = 0;
                    for (var message : messages) {
                        if (message.getReconsumeTimes() > 0) {
                            count++;
                        }
                    }
                    redeliveries = count;
                }
            } catch (RuntimeException ignored) {
                // 无法读取元数据时仍可测量消费耗时，不能影响业务确认。
            }
            started.put(context, new Attempt(System.nanoTime(), redeliveries));
        }

        /** 只读取 SDK 已判定的结果，重试、偏移量和确认均由原容器控制。 */
        @Override
        public void consumeMessageAfter(ConsumeMessageContext context) {
            finish(context, !context.isSuccess());
        }

        /** 跨线程原子地移除计时起点，重复回调不重复计量。 */
        private void finish(Object context, boolean failed) {
            var attempt = started.remove(context);
            if (attempt != null) {
                try {
                    long elapsed = System.nanoTime() - attempt.start();
                    if (CONSUME.equals(kind)) {
                        registry.consume(alias, elapsed, failed, attempt.redeliveries());
                    } else {
                        registry.record(kind, alias, "", elapsed, failed);
                    }
                } catch (RuntimeException ignored) {
                    // 保留原始发送异常和消费结果。
                }
            }
        }
    }
}
