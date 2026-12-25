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

package dev.macula.boot.starter.cloud.alibaba.sentinel;

import com.alibaba.csp.sentinel.Entry;
import com.alibaba.csp.sentinel.EntryType;
import com.alibaba.csp.sentinel.ResourceTypeConstants;
import com.alibaba.csp.sentinel.SphU;
import com.alibaba.csp.sentinel.Tracer;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 以调用方声明的固定操作名保护出站请求。禁止传入请求地址、参数和凭据。
 *
 * @author Rain
 * @since 6.1.0
 */
@FunctionalInterface
public interface SentinelOperations {

    /** 在网络 I/O 前申请单次调用，必须在同一线程完成并关闭。 */
    Scope http(String operation);

    /** 异步入口由完成回调释放。直通及用户实现可独立定制。 */
    default Scope asyncHttp(String operation) {
        return http(operation);
    }

    /** 返回适合测试、未开启保护或未装配 Sentinel 的执行入口。 */
    static SentinelOperations direct() {
        return Direct.INSTANCE;
    }

    /** 显式开启时才加载依赖 Sentinel 的实现。 */
    static SentinelOperations enabled() {
        return new SentinelOperations() {
            /** 同步请求绑定当前线程。 */
            @Override
            public Scope http(String operation) {
                return Active.open(operation, false);
            }

            /** 发送线程不持有后续响应的入口。 */
            @Override
            public Scope asyncHttp(String operation) {
                return Active.open(operation, true);
            }
        };
    }

    /**
     * 覆盖 RestClient 的实际发送及响应体读取。限流按传输失败处理，避免触发业务成功路径。
     *
     * @param operation 静态操作名，例如 dingtalk.userToken
     * @param request 使用原请求工厂的同步调用
     * @param <T> 响应类型
     * @return 业务客户端原始返回值
     */
    default <T> T rest(String operation, Supplier<T> request) {
        return SpringCall.execute(this, operation, request);
    }

    /**
     * 对已结束的请求记录状态。未取得响应即退出视为故障，例如超时、中断或连接失败。
     *
     * @since 6.1.0
     */
    interface Scope extends AutoCloseable {
        /** 按最终 HTTP 状态记录结果，保留上层对业务错误的解释。 */
        void response(int status);

        /** 释放并发占用，不向调用方增加受检异常。 */
        @Override
        void close();
    }

    /**
     * 同步响应的生命周期。读取失败立即释放，随后的正常关闭不能覆盖已记录的失败。
     *
     * @since 6.1.0
     */
    final class ResponseScope implements AutoCloseable {
        private Scope scope;

        /** 接管当前线程的请求名额。 */
        ResponseScope(Scope scope) {
            this.scope = scope;
        }

        /** 仅在整个读取过程未出错时登记响应状态。 */
        void response(int status) {
            if (scope != null) {
                scope.response(status);
            }
        }

        /** 响应体按原有方式读取，不提前缓存。 */
        InputStream observe(InputStream stream) {
            return new FilterInputStream(stream) {
                /** 标记单字节读取失败。 */
                @Override
                public int read() throws IOException {
                    try {
                        return super.read();
                    } catch (IOException failure) {
                        ResponseScope.this.close();
                        throw failure;
                    }
                }

                /** 标记批量读取失败。 */
                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
                    try {
                        return super.read(bytes, offset, length);
                    } catch (IOException failure) {
                        ResponseScope.this.close();
                        throw failure;
                    }
                }
            };
        }

        /** 自定义入口也只会被释放一次。 */
        @Override
        public void close() {
            if (scope != null) {
                var current = scope;
                scope = null;
                current.close();
            }
        }
    }

    /**
     * 可由调用方映射到既有的服务不可用分支，异常不携带调用参数。
     *
     * @since 6.1.0
     */
    final class Rejected extends IllegalStateException {
        private final boolean degraded;

        /** 未知拒绝不能触发熔断模拟。 */
        Rejected() {
            this(false);
        }

        /** 只保留本次入口拒绝分类，避免向调用方传播规则和上下文。 */
        private Rejected(boolean degraded) {
            super("Sentinel blocked the operation");
            this.degraded = degraded;
        }

        /** 只有 Sentinel 本身拒绝的熔断入口才允许走降级路径。 */
        boolean degraded() {
            return degraded;
        }
    }

    /**
     * 直通实现不依赖 Spring Web 或 Sentinel。
     *
     * @since 6.1.0
     */
    enum Direct implements SentinelOperations, Scope {
        INSTANCE;

        /** 无状态直通，不分配请求上下文。 */
        @Override
        public Scope http(String operation) {
            return this;
        }

        /** 未启用时不采集状态。 */
        @Override
        public void response(int status) {
        }

        /** 未申请资源，无需释放。 */
        @Override
        public void close() {
        }
    }

    /**
     * 隔离可选的 Spring Web 类型。
     *
     * @since 6.1.0
     */
    final class SpringCall {
        /** 仅提供内部调用桥接。 */
        private SpringCall() {
        }

        /** 4xx 等业务响应不累计为供应商故障。 */
        private static <T> T execute(SentinelOperations operations, String name, Supplier<T> request) {
            try (var scope = operations.http(name)) {
                try {
                    T result = request.get();
                    scope.response(200);
                    return result;
                } catch (RestClientResponseException failure) {
                    scope.response(failure.getStatusCode().value());
                    throw failure;
                }
            } catch (Rejected rejected) {
                throw new RestClientException("Downstream request blocked", rejected);
            }
        }
    }

    /**
     * 每次调用只持有一个 Sentinel 入口，不将第三方异常原文、返回值或请求参数交给 Sentinel。
     *
     * @since 6.1.0
     */
    final class Active implements Scope {
        private static final Pattern OPERATION = Pattern.compile("[a-zA-Z][a-zA-Z0-9_-]{0,47}(?:[.][a-zA-Z][a-zA-Z0-9_-]{0,47}){1,3}");
        private Entry entry;
        private boolean failed = true;

        /** 保存当前请求持有的入口。 */
        private Active(Entry entry) {
            this.entry = entry;
        }

        /** 目录和实际入口使用同一校验，避免把请求地址或参数记入元数据。 */
        static boolean validOperation(String operation) {
            return operation != null && operation.length() <= 160 && OPERATION.matcher(operation).matches();
        }

        /** 仅使用静态标识，拒绝把实际请求地址当成操作名。 */
        private static Scope open(String operation, boolean async) {
            if (!validOperation(operation)) {
                throw new IllegalArgumentException("Invalid HTTP operation name");
            }
            try {
                String name = "http." + operation;
                return new Active(async ? SphU.asyncEntry(name, ResourceTypeConstants.COMMON_WEB, EntryType.OUT, 1, new Object[0])
                    : SphU.entry(name, ResourceTypeConstants.COMMON_WEB, EntryType.OUT));
            } catch (BlockException blocked) {
                throw new Rejected(blocked instanceof DegradeException);
            }
        }

        /** 根据状态区分供应商故障与正常业务响应。 */
        @Override
        public void response(int status) {
            failed = status >= 500;
        }

        /** 只记录一次通用错误，随后释放。 */
        @Override
        public void close() {
            Entry current = entry;
            if (current != null) {
                entry = null;
                try {
                    if (failed) {
                        Tracer.traceEntry(new IllegalStateException("Downstream HTTP failure"), current);
                    }
                } finally {
                    current.exit();
                }
            }
        }
    }
}
