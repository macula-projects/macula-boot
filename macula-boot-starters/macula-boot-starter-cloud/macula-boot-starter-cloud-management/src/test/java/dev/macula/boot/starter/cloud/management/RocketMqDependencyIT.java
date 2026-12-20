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
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.hook.ConsumeMessageContext;
import org.apache.rocketmq.client.hook.ConsumeMessageHook;
import org.apache.rocketmq.client.hook.SendMessageContext;
import org.apache.rocketmq.client.hook.SendMessageHook;
import org.apache.rocketmq.client.impl.CommunicationMode;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 通过 RocketMQ SDK 的真实回调链验证生产、消费、异步终态和重试语义。
 *
 * @author Macula
 * @since 6.1.0
 */
class RocketMqDependencyIT {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withBean(DependencyRegistry.class)
        .withUserConfiguration(RocketMqDependencyCollector.Registration.class);

    /** 同一生产者经模板再次装配时只安装一次，异步提交不提前计为成功。 */
    @Test
    void recordsOnlyFinalSendOutcomesAcrossThreads() {
        var producer = new DefaultMQProducer("macula_it_producer");
        var client = producer.getDefaultMQProducerImpl();
        var userHook = mock(SendMessageHook.class);
        client.registerSendMessageHook(userHook);
        context.withBean("sender", DefaultMQProducer.class, () -> producer).run(ctx -> {
            var registry = ctx.getBean(DependencyRegistry.class);
            var template = new RocketMQTemplate();
            template.setProducer(producer);
            var collector = ctx.getBean(RocketMqDependencyCollector.class);
            assertThat(collector.postProcessAfterInitialization(template, "template")).isSameAs(template);
            var send = new SendMessageContext();
            send.setCommunicationMode(CommunicationMode.ASYNC);
            send.setMessage(message("private_topic"));
            send.setProps(Map.of("trace", "original"));
            send.setMqTraceContext(userHook);
            client.executeSendMessageHookBefore(send);
            client.executeSendMessageHookAfter(send);
            assertThat(entry(registry, "ROCKETMQ_SEND").calls()).isZero();
            var success = new SendResult();
            success.setSendStatus(SendStatus.SEND_OK);
            CompletableFuture.runAsync(() -> {
                send.setSendResult(success);
                client.executeSendMessageHookAfter(send);
            }).get(3, TimeUnit.SECONDS);
            client.executeSendMessageHookAfter(send);
            verify(userHook).sendMessageBefore(send);
            verify(userHook, times(3)).sendMessageAfter(send);
            assertThat(send.getMqTraceContext()).isSameAs(userHook);
            assertThat(send.getProps()).containsExactlyEntriesOf(Map.of("trace", "original"));
            assertThat(send.getSendResult()).isSameAs(success);

            var failed = new SendMessageContext();
            failed.setCommunicationMode(CommunicationMode.ASYNC);
            client.executeSendMessageHookBefore(failed);
            var exception = new IllegalStateException("private_failure");
            failed.setException(exception);
            client.executeSendMessageHookAfter(failed);
            assertThat(failed.getException()).isSameAs(exception);

            var timedOut = new SendMessageContext();
            timedOut.setCommunicationMode(CommunicationMode.SYNC);
            client.executeSendMessageHookBefore(timedOut);
            var timeout = new SendResult();
            timeout.setSendStatus(SendStatus.FLUSH_DISK_TIMEOUT);
            timedOut.setSendResult(timeout);
            client.executeSendMessageHookAfter(timedOut);
            assertThat(registry.snapshot().entries()).hasSize(1);
            var result = entry(registry, "ROCKETMQ_SEND");
            assertThat(result.alias()).isEqualTo("sender");
            assertThat(result.calls()).isEqualTo(3);
            assertThat(result.failures()).isEqualTo(2);
            assertThat(result.totalNanos()).isPositive();
            assertThat(result.toString()).doesNotContain("private_topic", "private_body", "private_failure");
        });
    }

    /** 监听容器内部创建的消费者也应采集，只读消费结果，保留原有追踪与重试信号。 */
    @Test
    void observesConsumerWithoutChangingAcknowledgements() {
        context.run(ctx -> {
            var registry = ctx.getBean(DependencyRegistry.class);
            var container = new DefaultRocketMQListenerContainer();
            var consumer = new DefaultMQPushConsumer("macula_it_consumer");
            var client = consumer.getDefaultMQPushConsumerImpl();
            var userHook = mock(ConsumeMessageHook.class);
            client.registerConsumeMessageHook(userHook);
            container.setConsumer(consumer);
            var collector = ctx.getBean(RocketMqDependencyCollector.class);
            assertThat(collector.postProcessAfterInitialization(container, "listener")).isSameAs(container);
            assertThat(collector.postProcessAfterInitialization(consumer, "consumer")).isSameAs(consumer);
            var attempt = new ConsumeMessageContext();
            attempt.setMsgList(List.of(new MessageExt()));
            attempt.setMqTraceContext(userHook);
            attempt.setProps(Map.of("trace", "original"));
            client.executeHookBefore(attempt);
            attempt.setSuccess(false);
            attempt.setStatus("RECONSUME_LATER");
            client.executeHookAfter(attempt);
            assertThat(attempt.isSuccess()).isFalse();
            assertThat(attempt.getStatus()).isEqualTo("RECONSUME_LATER");
            assertThat(attempt.getMqTraceContext()).isSameAs(userHook);
            assertThat(attempt.getProps()).containsExactlyEntriesOf(Map.of("trace", "original"));
            verify(userHook).consumeMessageAfter(attempt);
            var retry = new ConsumeMessageContext();
            var redelivered = new MessageExt();
            redelivered.setReconsumeTimes(3);
            retry.setMsgList(List.of(new MessageExt(), redelivered));
            client.executeHookBefore(retry);
            redelivered.setReconsumeTimes(0);
            retry.setSuccess(true);
            retry.setStatus("CONSUME_SUCCESS");
            client.executeHookAfter(retry);
            assertThat(retry.isSuccess()).isTrue();
            assertThat(registry.snapshot().entries()).hasSize(1);
            var result = entry(registry, "ROCKETMQ_CONSUME");
            assertThat(result.alias()).isEqualTo("listener");
            assertThat(result.consumption().redeliveries()).isOne();
            assertThat(result.calls()).isEqualTo(2);
            assertThat(result.failures()).isOne();
            assertThat(result.totalNanos()).isPositive();
        });
    }

    /** 仅在显式提供隔离回环 NameServer 时发送一条测试消息，首次要求重试，第二次确认。 */
    @Test
    @EnabledIfSystemProperty(named = "macula.it.rocketmq.nameserver", matches = "127\\.0\\.0\\.1:[0-9]{1,5}")
    void realBrokerRetriesOnceAndKeepsTheAsyncCallback() {
        String address = System.getProperty("macula.it.rocketmq.nameserver");
        String prefix = "macula_it_" + UUID.randomUUID().toString().replace("-", "");
        var producer = new DefaultMQProducer(prefix + "_producer");
        producer.setNamesrvAddr(address);
        var consumer = new DefaultMQPushConsumer(prefix + "_consumer");
        consumer.setNamesrvAddr(address);
        consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        var attempts = new AtomicInteger();
        consumer.registerMessageListener((MessageListenerConcurrently)(messages, delivery) -> {
            delivery.setDelayLevelWhenNextConsume(1);
            return attempts.incrementAndGet() == 1 ? ConsumeConcurrentlyStatus.RECONSUME_LATER
                : ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        context.withBean("sender", DefaultMQProducer.class, () -> producer)
            .withBean("receiver", DefaultMQPushConsumer.class, () -> consumer).run(ctx -> {
                var registry = ctx.getBean(DependencyRegistry.class);
                try {
                    producer.start();
                    var callback = new CompletableFuture<SendResult>();
                    producer.send(message(prefix), new SendCallback() {
                        /** 直接观察客户端最终确认。 */
                        @Override
                        public void onSuccess(SendResult result) {
                            callback.complete(result);
                        }

                        /** 将客户端发送失败传播给测试。 */
                        @Override
                        public void onException(Throwable failure) {
                            callback.completeExceptionally(failure);
                        }
                    });
                    assertThat(callback.get(10, TimeUnit.SECONDS).getSendStatus()).isEqualTo(SendStatus.SEND_OK);
                    consumer.subscribe(prefix, "*");
                    consumer.start();
                    await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                        var sent = entry(registry, "ROCKETMQ_SEND");
                        var consumed = entry(registry, "ROCKETMQ_CONSUME");
                        assertThat(sent.calls()).isOne();
                        assertThat(sent.failures()).isZero();
                        assertThat(consumed.calls()).isEqualTo(2);
                        assertThat(consumed.failures()).isOne();
                        assertThat(consumed.consumption().redeliveries()).isOne();
                        assertThat(attempts).hasValue(2);
                    });
                } finally {
                    consumer.shutdown();
                    producer.shutdown();
                }
            });
    }

    /** 测试正文只能出现在客户端消息中。 */
    private Message message(String topic) {
        return new Message(topic, "private_body".getBytes(StandardCharsets.UTF_8));
    }

    /** 独立检查发送与消费两个方向的计数。 */
    private DependencySnapshot.Entry entry(DependencyRegistry registry, String kind) {
        return registry.snapshot().entries().stream().filter(item -> item.kind().equals(kind)).findFirst().orElseThrow();
    }
}
