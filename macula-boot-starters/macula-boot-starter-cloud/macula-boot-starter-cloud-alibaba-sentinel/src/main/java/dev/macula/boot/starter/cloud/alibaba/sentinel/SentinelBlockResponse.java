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

import com.alibaba.csp.sentinel.slots.block.BlockException;
import com.alibaba.csp.sentinel.slots.block.authority.AuthorityException;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeException;
import com.alibaba.csp.sentinel.slots.block.flow.FlowException;
import com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowException;
import com.alibaba.csp.sentinel.slots.system.SystemBlockException;
import dev.macula.boot.result.ApiResultCode;
import dev.macula.boot.result.Result;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

/**
 * Servlet 和网关入口共用的 Sentinel 拒绝响应，禁止从异常中提取请求、资源或规则内容。
 *
 * @author Macula
 * @since 6.1.0
 */
public enum SentinelBlockResponse {
    LIMITED(HttpStatus.TOO_MANY_REQUESTS, ApiResultCode.FLOW_LIMITING),
    DEGRADED(HttpStatus.SERVICE_UNAVAILABLE, ApiResultCode.DEGRADATION),
    FORBIDDEN(HttpStatus.FORBIDDEN, ApiResultCode.ACCESS_UNAUTHORIZED),
    UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, ApiResultCode.FAILED);

    public static final MediaType CONTENT_TYPE = new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8);

    private static final boolean HAS_PARAM_FLOW = ClassUtils.isPresent(
        "com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowException", SentinelBlockResponse.class.getClassLoader());

    private final HttpStatus status;
    private final byte[] body;

    /** 只序列化固定的公共错误码，拒绝高峰期间不再按请求执行 JSON 转换。 */
    SentinelBlockResponse(HttpStatus status, ApiResultCode code) {
        this.status = status;
        this.body = JsonMapper.shared().writeValueAsBytes(Result.failed(code));
    }

    /**
     * 按入口拒绝类型映射，未知类型仍返回失败。
     *
     * @param rejection 入口适配器捕获的 Sentinel 异常
     * @return 对应的固定拒绝响应
     */
    public static SentinelBlockResponse from(BlockException rejection) {
        // 网关参数与路由流控都使用 ParamFlowException，纯 MVC 应用可以裁剪热点模块。
        if (rejection instanceof FlowException || HAS_PARAM_FLOW && rejection instanceof ParamFlowException) {
            return LIMITED;
        }
        if (rejection instanceof DegradeException || rejection instanceof SystemBlockException) {
            return DEGRADED;
        }
        if (rejection instanceof AuthorityException) {
            return FORBIDDEN;
        }
        return UNAVAILABLE;
    }

    /** 返回拒绝对应的 HTTP 状态码。 */
    public HttpStatus status() {
        return status;
    }

    /** 返回独立的 UTF-8 JSON 字节，避免写响应时修改共享内容。 */
    public byte[] body() {
        return body.clone();
    }
}
