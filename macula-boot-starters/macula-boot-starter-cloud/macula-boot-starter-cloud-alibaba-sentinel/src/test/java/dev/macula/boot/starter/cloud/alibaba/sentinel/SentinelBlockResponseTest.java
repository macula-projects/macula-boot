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
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证入口拒绝的 HTTP 状态和可公开的 Result 内容。
 *
 * @author Macula
 * @since 6.1.0
 */
class SentinelBlockResponseTest {

    /** 包括未知异常在内的每种拒绝都只返回固定字段，不能带出参数或异常详情。 */
    @Test
    void writesOnlyFixedPublicResults() {
        verify(new FlowException("private-limit"), 429, ApiResultCode.FLOW_LIMITING);
        verify(new ParamFlowException("private-path", "private-argument"), 429, ApiResultCode.FLOW_LIMITING);
        verify(new DegradeException("private-failure"), 503, ApiResultCode.DEGRADATION);
        verify(new SystemBlockException("private-resource", "private-metric"), 503, ApiResultCode.DEGRADATION);
        verify(new AuthorityException("private-origin"), 403, ApiResultCode.ACCESS_UNAUTHORIZED);
        verify(new BlockException("private-detail") { }, 503, ApiResultCode.FAILED);
    }

    /** 逐字节比对完整响应，并确认修改本次响应不影响后续请求。 */
    private static void verify(BlockException exception, int status, ApiResultCode code) {
        var response = SentinelBlockResponse.from(exception);
        assertThat(response.status().value()).isEqualTo(status);
        assertThat(SentinelBlockResponse.CONTENT_TYPE.getCharset()).isEqualTo(StandardCharsets.UTF_8);
        var expected = JsonMapper.shared().writeValueAsBytes(Result.failed(code));
        var body = response.body();
        assertThat(body).isEqualTo(expected);
        body[0] = 0;
        assertThat(response.body()).isEqualTo(expected);
    }
}
