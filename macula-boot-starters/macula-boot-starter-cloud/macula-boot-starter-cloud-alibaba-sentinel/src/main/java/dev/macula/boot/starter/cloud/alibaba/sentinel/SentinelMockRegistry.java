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

import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Method;
import java.net.URI;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BiFunction;

/**
 * 本机契约和经过远端核实的不可变响应。调用线程只读取内存，命中不向 Sentinel 回填一次成功。
 *
 * @author Rain
 * @since 6.1.0
 */
final class SentinelMockRegistry {
    /**
     * 应用可以同时提供旧的单方法契约和只读查询客户端。
     *
     * @since 6.1.0
     */
    sealed interface Source permits SentinelMockContract, SentinelMockContract.JsonQueries {
        /** 统一展开后再处理同名冲突和数量限制。 */
        List<SentinelMockContract> contracts();
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Map<String, SentinelMockContract> contracts;
    private final Map<String, LongAdder> hits = new HashMap<>();
    private volatile State current;
    private volatile Fingerprint fingerprint;

    /**
     * 熔断高峰不能为每次拒绝序列化整份规则。只比较与 Sentinel 可变对象分离的副本。
     *
     * @since 6.1.0
     */
    private record Fingerprint(List<DegradeRule> rules, String digest) {
    }


    /**
     * 一次远端复核的完整结果。撤销时整体丢弃，不能拼接两批配置。
     *
     * @since 6.1.0
     */
    private record State(String binding, String digest, Map<String, SentinelMockDocument.Item> responses) {
    }

    /** 同名资源的归属不明确时，整个应用不开放模拟响应。 */
    SentinelMockRegistry(List<? extends Source> declarations) {
        var index = new LinkedHashMap<String, SentinelMockContract>();
        for (var declaration : declarations.stream().flatMap(source -> source.contracts().stream()).toList()) {
            var name = declaration.schema().resource();
            if (index.putIfAbsent(name, declaration) != null || index.size() > SentinelMockDocument.LIMIT) {
                index.clear();
                break;
            }
        }
        contracts = Map.copyOf(index);
        contracts.keySet().forEach(name -> hits.put(name, new LongAdder()));
    }

    /** 没有明确声明时不建立连接。 */
    boolean enabled() {
        return !contracts.isEmpty();
    }

    /** 实际规则未变时复用规范化摘要。规则内容改变即重新计算，禁止依赖对象引用或时间窗口。 */
    private Fingerprint loaded(List<DegradeRule> rules) {
        var previous = fingerprint;
        if (previous != null && previous.rules.equals(rules)) {
            return previous;
        }
        var stable = rules.stream().map(rule -> JSON.treeToValue(JSON.valueToTree(rule), DegradeRule.class)).toList();
        var result = new Fingerprint(stable, SentinelSnapshotEndpoint.digest(stable));
        fingerprint = result;
        return result;
    }

    /** 断连、改绑或收到通知即停用，不能等下一次远端读取成功。 */
    void invalidate() {
        current = null;
    }

    /** 只接收独立订阅完成代次校验后的原文，文件不存在与显式清空均停用。 */
    void install(String binding, String document) {
        try {
            var entries = new HashMap<String, SentinelMockDocument.Item>();
            String text = document == null ? "[]" : document;
            for (var item : SentinelMockDocument.parse(text)) {
                var contract = contracts.get(item.resource());
                if (contract == null) {
                    invalidate();
                    return;
                }
                SentinelMockDocument.validate(item, contract.schema());
                entries.put(item.resource(), item);
            }
            current = new State(binding, SentinelMockDocument.digest(text), Map.copyOf(entries));
        } catch (RuntimeException invalid) {
            invalidate();
        }
    }

    /** 仅显式约定的 JSON 操作需要把熔断异常交还业务方优先处理。 */
    boolean json(String operation) {
        var contract = contracts.get("http." + operation);
        return contract != null && SentinelMockDocument.JSON_FORMAT.equals(contract.schema().format());
    }

    /** 含有 JSON 契约的文件需要独立核实实际装配的第三方 Feign 保护器。 */
    boolean hasJsonContracts() {
        return contracts.values().stream().anyMatch(contract -> SentinelMockDocument.JSON_FORMAT.equals(contract.schema().format()));
    }

    /** 构造真实方法声明的业务类型，不经过用户提供的地址、动态反序列化或重试。 */
    Object feign(String operation, Method method) {
        return resolve(operation, (contract, item) -> contract.create(method, item.response()));
    }

    /** 固定目标只返回按有限字段生成的 JSON 字节，不复用有状态的流。 */
    byte[] rest(String operation, URI uri) {
        return resolve(operation, (contract, item) -> contract.matches(uri) ? JSON.writeValueAsBytes(item.response()) : null);
    }

    /** 仅在本机加载相同版本的整份熔断规则且存在目标规则时才执行，撤销优先于正在构造的值。 */
    private <T> T resolve(String operation, BiFunction<SentinelMockContract, SentinelMockDocument.Item, T> construct) {
        var state = current;
        String resource = "http." + operation;
        if (state == null || !state.responses.containsKey(resource) || Thread.currentThread().isInterrupted()) {
            return null;
        }
        try {
            var item = state.responses.get(resource);
            var loaded = loaded(DegradeRuleManager.getRules());
            if (!item.degradeDigest().equals(loaded.digest)
                || loaded.rules.stream().noneMatch(rule -> resource.equals(rule.getResource()))) {
                return null;
            }
            T result = construct.apply(contracts.get(resource), item);
            if (result != null && current == state && loaded.rules.equals(DegradeRuleManager.getRules())) {
                hits.get(resource).increment();
                return result;
            }
        } catch (RuntimeException invalid) {
            // 业务构造器、规则或编码不符合约定时保留原始拒绝，错误可能包含响应值。
        }
        return null;
    }

    /** 快照仅公开已核实的订阅与字段约束，命中是实例进程累计值，不能代替当前加载状态。 */
    Map<String, Object> snapshot() {
        var state = current;
        if (state == null) {
            return Map.of();
        }
        List<DegradeRule> rules = DegradeRuleManager.getRules();
        var digest = SentinelSnapshotEndpoint.digest(rules);
        var active = state.responses.values().stream().filter(item -> item.degradeDigest().equals(digest))
            .map(SentinelMockDocument.Item::resource)
            .filter(name -> rules.stream().anyMatch(rule -> name.equals(rule.getResource()))).sorted().toList();
        var counts = new LinkedHashMap<String, String>();
        hits.forEach((name, value) -> counts.put(name, value.toString()));
        if (current != state) {
            return Map.of();
        }
        return Map.of("bindingDigest", state.binding, "digest", state.digest, "hits", counts, "activeResources", active,
            "jsonFormatVersion", SentinelMockDocument.JSON_FORMAT_VERSION,
            "contracts", contracts.values().stream().map(SentinelMockContract::schema).toList());
    }
}
