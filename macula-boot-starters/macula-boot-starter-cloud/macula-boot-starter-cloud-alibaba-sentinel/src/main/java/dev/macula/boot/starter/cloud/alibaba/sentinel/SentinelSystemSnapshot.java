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

import com.alibaba.csp.sentinel.Constants;
import com.alibaba.csp.sentinel.slots.system.SystemRuleManager;

/**
 * 使用与系统保护规则一致的 Sentinel 入口节点，避免重复统计调用链上的内部资源。
 *
 * @author Rain
 * @since 6.1.0
 */
record SentinelSystemSnapshot(Double cpu, Double load, double inboundQps, int threads, double avgRt) {

    /** 仅从本实例读取，不以进程 CPU 或任意资源累加值替代系统指标。 */
    static SentinelSystemSnapshot read() {
        var node = Constants.ENTRY_NODE;
        return new SentinelSystemSnapshot(measure(SystemRuleManager.getCurrentCpuUsage()),
            measure(SystemRuleManager.getCurrentSystemAvgLoad()), node.passQps(), node.curThreadNum(), node.avgRt());
    }

    /** 采样器未就绪或平台不支持的读数在 JSON 中保留空值。 */
    private static Double measure(double number) {
        return number >= 0 && Double.isFinite(number) ? number : null;
    }
}
