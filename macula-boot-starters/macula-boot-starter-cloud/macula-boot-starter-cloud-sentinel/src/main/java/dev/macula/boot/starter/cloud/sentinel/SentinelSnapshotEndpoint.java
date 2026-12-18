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

package dev.macula.boot.starter.cloud.sentinel;

import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiDefinition;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiPathPredicateItem;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiPredicateItem;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.GatewayApiDefinitionManager;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayFlowRule;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayRuleManager;
import com.alibaba.csp.sentinel.slots.block.authority.AuthorityRule;
import com.alibaba.csp.sentinel.slots.block.authority.AuthorityRuleManager;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.alibaba.csp.sentinel.slots.block.degrade.circuitbreaker.EventObserverRegistry;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.FlowRuleManager;
import com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowRule;
import com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowRuleManager;
import com.alibaba.csp.sentinel.slots.clusterbuilder.ClusterBuilderSlot;
import com.alibaba.csp.sentinel.slots.system.SystemRule;
import com.alibaba.csp.sentinel.slots.system.SystemRuleManager;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.web.annotation.WebEndpoint;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 读取有界资源指标、规则摘要和实际观测到的断路器状态，绝不透出规则参数或数据源凭据。
 *
 * @author Rain
 * @since 6.1.0
 */
@WebEndpoint(id = "sentinelruntime")
public class SentinelSnapshotEndpoint implements AutoCloseable {

    private static final int MAX_RESOURCES = 256;
    private static final int MAX_RULES = 1024;
    private static final String FLOW = "flow";
    private static final String DEGRADE = "degrade";
    private static final String SYSTEM = "system";
    private static final String AUTHORITY = "authority";
    private static final String PARAM = "param-flow";
    private static final String GATEWAY = "gw-flow";
    private static final String API_GROUP = "gw-api-group";
    private static final JsonMapper JSON = JsonMapper.builder().enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY).build();

    private final String observer = "macula-" + UUID.randomUUID();
    private final Map<DegradeRule, String> states = new ConcurrentHashMap<>();

    private final Environment environment;
    private final boolean originParser;
    private final boolean gateway;
    private final Function<Set<String>, Map<String, String>> bindings;

    /**
     * 只观察状态变更，不推断尚未观测到的状态。
     *
     * @param environment 核对应用名称和实际激活的环境，避免跨环境判断
     * @param originParser 是否已注册请求来源解析器
     * @param gateway 是否已注册网关适配过滤器
     */
    public SentinelSnapshotEndpoint(Environment environment, boolean originParser, boolean gateway) {
        this(environment, originParser, gateway, types -> Map.of());
    }

    /** 针对实例支持的规则类型采集绑定摘要，不因存在数据源而放开缺失的适配器。 */
    SentinelSnapshotEndpoint(Environment environment, boolean originParser, boolean gateway,
                             Function<Set<String>, Map<String, String>> bindings) {
        this.bindings = bindings;
        this.environment = environment;
        this.originParser = originParser;
        this.gateway = gateway;
        EventObserverRegistry.getInstance().addStateChangeObserver(observer, (before, after, rule, value) -> {
            if (states.size() < MAX_RULES || states.containsKey(rule)) {
                states.put(rule, after.name());
            }
        });
    }

    /** 容器关闭时解除进程级监听，防止重启后泄漏。 */
    @Override
    public void close() {
        EventObserverRegistry.getInstance().removeStateChangeObserver(observer);
    }

    /**
     * 按实际装载类型提供摘要。规则集超限不生成不完整摘要。
     *
     * @return 当前进程可供核对的证据
     */
    @ReadOperation
    public Map<String, Object> snapshot() {
        var rules = new LinkedHashMap<String, Collection<?>>();
        rules.put(FLOW, FlowRuleManager.getRules());
        var breakers = DegradeRuleManager.getRules();
        rules.put(DEGRADE, breakers);
        rules.put(SYSTEM, SystemRuleManager.getRules());
        if (originParser) {
            rules.put(AUTHORITY, AuthorityRuleManager.getRules());
        }
        ClassLoader loader = getClass().getClassLoader();
        if (ClassUtils.isPresent("com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowRuleManager", loader)) {
            rules.put(PARAM, ParamFlowRuleManager.getRules());
        }
        if (gateway) {
            rules.put(GATEWAY, GatewayRuleManager.getRules());
            rules.put(API_GROUP, GatewayApiDefinitionManager.getApiDefinitions());
        }
        var digests = new LinkedHashMap<String, String>();
        rules.forEach((type, list) -> {
            if (list.size() <= MAX_RULES) {
                digests.put(type, digest(list));
            }
        });
        states.keySet().retainAll(Set.copyOf(breakers));
        var nodes = ClusterBuilderSlot.getClusterNodeMap();
        var resources = new ArrayList<Map<String, Object>>();
        for (var entry : nodes.entrySet()) {
            if (resources.size() >= MAX_RESOURCES) {
                break;
            }
            String name = entry.getKey().getName();
            if (name.length() > 256 || name.contains("?") || name.codePoints().anyMatch(Character::isISOControl)) {
                continue;
            }
            var node = entry.getValue();
            var observed = states.entrySet().stream().filter(item -> name.equals(item.getKey().getResource()))
                .map(Map.Entry::getValue).sorted().toList();
            resources.add(Map.of("name", name, "passQps", node.passQps(), "blockQps", node.blockQps(),
                "exceptionQps", node.exceptionQps(), "avgRt", node.avgRt(), "states", observed));
        }
        return Map.of("enabled", true, "types", rules.keySet(), "ruleDigests", digests, "resources", resources,
            "bindingDigests", bindings.apply(rules.keySet()),
            "profiles", environment.getActiveProfiles(), "applicationName", environment.getProperty("spring.application.name", ""),
            "truncated", resources.size() < nodes.size() || digests.size() != rules.size());
    }

    /**
     * 将配置中心的 JSON 转为运行时规则后再比较，避免缺省字段和规则顺序造成误判。
     *
     * @param type Sentinel 规则类型
     * @param json 完整规则数组
     * @return 规则摘要
     * @throws IllegalArgumentException 类型、结构或规则数量不符合约定
     */
    public static String ruleDigest(String type, String json) {
        var array = JSON.readTree(json);
        if (!array.isArray() || array.size() > MAX_RULES) {
            throw new IllegalArgumentException("Invalid Sentinel rule array");
        }
        Class<?> model = switch (type) {
            case FLOW -> FlowRule.class;
            case DEGRADE -> DegradeRule.class;
            case SYSTEM -> SystemRule.class;
            case AUTHORITY -> AuthorityRule.class;
            case PARAM -> ParamFlowRule.class;
            case GATEWAY -> GatewayFlowRule.class;
            case API_GROUP -> ApiDefinition.class;
            default -> throw new IllegalArgumentException("Unsupported Sentinel rule type");
        };
        var rules = new ArrayList<Object>();
        for (var item : array) {
            if (API_GROUP.equals(type)) {
                var definition = new ApiDefinition(item.path("apiName").asString());
                // 可选的网关类型不出现在方法签名中，避免普通 Servlet 服务反射时加载适配器。
                var predicates = new HashSet<ApiPredicateItem>();
                for (var row : item.path("predicateItems")) {
                    predicates.add(JSON.treeToValue(row, ApiPathPredicateItem.class));
                }
                definition.setPredicateItems(predicates);
                rules.add(definition);
            } else {
                rules.add(JSON.treeToValue(item, model));
            }
        }
        return digest(rules);
    }

    /**
     * 按规则类型和物理目标生成订阅摘要，治理服务以相同顺序核对。连接凭据不参与计算。
     *
     * @return 对有序字段数组计算的 SHA-256，用于区别不同中心、空间、分组和 Data ID
     */
    public static String bindingDigest(String type, String servers, String namespace, String group, String dataId) {
        return sha256(JSON.writeValueAsString(List.of(type, servers, namespace, group, dataId)));
    }

    /** 以规范化后的规则集合生成 SHA-256，不返回原始规则内容。 */
    private static String digest(Collection<?> rules) {
        String value = rules.stream().map(JSON::writeValueAsString).sorted().collect(Collectors.joining(",", "[", "]"));
        return sha256(value);
    }

    /** 固定以 UTF-8 计算，保证实例与治理端的结果一致。 */
    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
