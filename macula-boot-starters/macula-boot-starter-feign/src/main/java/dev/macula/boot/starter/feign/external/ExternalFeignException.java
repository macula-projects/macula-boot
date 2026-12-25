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

package dev.macula.boot.starter.feign.external;

/**
 * 对外调用的安全失败结果，仅保留业务需要的分类和经过白名单筛选的诊断。
 * 禁止附加 Feign 请求、原文、异常链和 suppressed 异常。
 *
 * @author Rain
 * @since 6.1.0
 */
public class ExternalFeignException extends RuntimeException {

    private final Reason reason;

    /** 只允许固定分类作为消息。 */
    public ExternalFeignException(Reason reason) {
        super(reason.name(), null, false, true);
        this.reason = reason;
    }

    /** 返回不含原始请求信息的传输分类。 */
    public Reason reason() {
        return reason;
    }

    /**
     * 调用方据此保留原超时、中断和响应超限语义。
     *
     * @since 6.1.0
     */
    public enum Reason {
        UNAVAILABLE, REJECTED, TIMEOUT, INTERRUPTED, TOO_LARGE, HTTP
    }

    /**
     * 仅由应用配置提供，返回允许输出的有限字段，不能返回原始响应。
     *
     * @since 6.1.0
     */
    @FunctionalInterface
    public interface Diagnostics {
        /** 提取已知数字错误码与固定权限名，不识别时返回空串。 */
        String project(String operation, byte[] body);
    }

    /**
     * 厂商已返回非成功状态，与无响应的网络故障区分。
     *
     * @since 6.1.0
     */
    public static final class Status extends ExternalFeignException {
        private final int status;
        private final String details;

        /** 使用已投影的诊断数据，异常消息不包含诊断内容。 */
        public Status(int status, String details) {
            super(Reason.HTTP);
            this.status = status;
            this.details = details;
        }

        /** 返回原始 HTTP 状态码。 */
        public int status() {
            return status;
        }

        /** 仅供既有诊断和厂商错误分类使用。 */
        public String details() {
            return details;
        }
    }
}
