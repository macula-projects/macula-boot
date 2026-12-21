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
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiDefinition;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiPathPredicateItem;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.ApiPredicateItem;
import com.alibaba.csp.sentinel.adapter.gateway.common.api.GatewayApiDefinitionManager;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayFlowRule;
import com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayRuleManager;
import com.alibaba.csp.sentinel.slots.block.AbstractRule;
import com.alibaba.csp.sentinel.slots.block.RuleConstant;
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
import java.util.function.Supplier;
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

    private final Supplier<Map<String, Object>> mock;
    private final String observer = "macula-" + UUID.randomUUID();
    private final Map<DegradeRule, String> states = new ConcurrentHashMap<>();

    private final Supplier<SentinelResourceIntrospector> metadata;
    private final Environment environment;
    private final boolean originParser;
    private final boolean gateway;
    private final boolean paramFlow;
    private final SentinelFlowCounter flowCounter;
    private final SentinelOutboundCounter outboundCounter;
    private final Function<Set<String>, Map<String, String>> bindings;

    /**
     * 只观察注册后的状态变更、限流和出站调用，不推断早于端点创建的事件。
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
        this(environment, originParser, gateway, bindings, SentinelResourceIntrospector::new);
    }

    /** 按需读取单例就绪后的声明目录，不在应用初始化时访问业务 Bean。 */
    SentinelSnapshotEndpoint(Environment environment, boolean originParser, boolean gateway,
                             Function<Set<String>, Map<String, String>> bindings,
                             Supplier<SentinelResourceIntrospector> metadata) {
        this(environment, originParser, gateway, bindings, metadata, SentinelSnapshotEndpoint.class.getClassLoader());
    }

    /** 根据应用实际可用的 Sentinel 扩展注册只读监听，缺少回调时仍保留原有资源指标。 */
    SentinelSnapshotEndpoint(Environment environment, boolean originParser, boolean gateway,
                             Function<Set<String>, Map<String, String>> bindings,
                             Supplier<SentinelResourceIntrospector> metadata, ClassLoader loader) {
        this(environment, originParser, gateway, bindings, metadata, loader, Map::of);
    }

    /** 按端点注册可用的统计回调。仅在有效订阅存在时读取不含正文的可用契约和命中数。 */
    SentinelSnapshotEndpoint(Environment environment, boolean originParser, boolean gateway,
                             Function<Set<String>, Map<String, String>> bindings,
                             Supplier<SentinelResourceIntrospector> metadata, ClassLoader loader,
                             Supplier<Map<String, Object>> mock) {
        this.mock = mock;
        this.metadata = metadata;
        this.bindings = bindings;
        this.environment = environment;
        this.originParser = originParser;
        this.gateway = gateway;
        this.paramFlow = ClassUtils.isPresent("com.alibaba.csp.sentinel.slots.block.flow.param.ParamFlowRuleManager", loader);
        this.flowCounter = ClassUtils.isPresent("com.alibaba.csp.sentinel.slots.statistic.StatisticSlotCallbackRegistry", loader)
            ? new SentinelFlowCounter(observer, paramFlow) : null;
        this.outboundCounter = flowCounter != null ? new SentinelOutboundCounter(observer, Constants.MAX_SLOT_CHAIN_SIZE) : null;
        EventObserverRegistry.getInstance().addStateChangeObserver(observer, (before, after, rule, value) -> {
            if (states.size() < MAX_RULES || states.containsKey(rule)) {
                states.put(rule, after.name());
            }
        });
    }

    /** 容器关闭时移除本端点的统计回调和断路器监听，避免重启后重复采集。 */
    @Override
    public void close() {
        if (flowCounter != null) {
            flowCounter.close();
            outboundCounter.close();
        }
        EventObserverRegistry.getInstance().removeStateChangeObserver(observer);
    }

    /**
     * 按类型提供完整规则摘要，单独标记运行资源过滤或超限。仅在相应回调可用时报告累计次数。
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
        if (paramFlow) {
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
        var catalog = metadata.get();
        var nodes = ClusterBuilderSlot.getClusterNodeMap();
        var resources = new ArrayList<Map<String, Object>>();
        boolean resourcesTruncated = false;
        boolean flowAvailable = flowCounter != null && flowCounter.registered();
        for (var entry : nodes.entrySet()) {
            if (resources.size() >= MAX_RESOURCES) {
                resourcesTruncated = true;
                break;
            }
            String name = entry.getKey().getName();
            var description = catalog.describe(entry.getKey(), gateway);
            if (description == null) {
                // 包含动态参数等不可展示的名称只影响资源列表，不能用原名补齐，也不影响规则摘要。
                resourcesTruncated = true;
                continue;
            }
            var node = entry.getValue();
            var observed = states.entrySet().stream().filter(item -> name.equals(item.getKey().getResource()))
                .map(Map.Entry::getValue).sorted().toList();
            var row = new LinkedHashMap<String, Object>(Map.of("name", name, "passQps", node.passQps(), "blockQps", node.blockQps(),
                "exceptionQps", node.exceptionQps(), "avgRt", node.avgRt(), "states", observed,
                "entryType", entry.getKey().getEntryType().name(), "resourceType", entry.getKey().getResourceType(),
                "metadata", description));
            if (flowAvailable) {
                row.put("flowBlocked", flowCounter.count(node));
            }
            // 出站方向还包括自定义埋点，只为已识别的下游资源展示已完成调用。
            if (outboundCounter != null && description.kind() == SentinelResourceMetadata.Kind.OUTBOUND) {
                var calls = outboundCounter.snapshot(node);
                if (!calls.isEmpty()) {
                    row.put("calls", calls);
                }
            }
            resources.add(row);
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("enabled", true);
        var evidence = mock.get();
        if (!evidence.isEmpty()) {
            result.put(SentinelMockDocument.TYPE, evidence);
        }
        result.put("types", rules.keySet());
        result.put("ruleDigests", digests);
        result.put("resources", resources);
        result.put("resourcesTruncated", resourcesTruncated);
        result.put("system", SentinelSystemSnapshot.read());
        result.put("declarations", catalog.candidates());
        var names = catalog.verifiedNames();
        if (!names.isEmpty()) {
            result.put("verifiedNames", names);
        }
        var web = catalog.webMapping();
        if (web != null) {
            result.put("webMapping", web);
        }
        result.put("catalogTruncated", catalog.truncated());
        result.putAll(Map.of(
            "bindingDigests", bindings.apply(rules.keySet()),
            "profiles", environment.getActiveProfiles(), "applicationName", environment.getProperty("spring.application.name", ""),
            // 旧治理端仍读取综合标志，新端按具体类型核对 ruleDigests。
            "truncated", resourcesTruncated || digests.size() != rules.size()));
        return result;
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
        if (SYSTEM.equals(type)) {
            return digest(systemRules(array));
        }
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
                var rule = JSON.treeToValue(item, model);
                // 参数流控和熔断管理器会在接收时补全默认来源，否则已加载的规则会始终显示待核验。
                if ((PARAM.equals(type) || DEGRADE.equals(type) || FLOW.equals(type)) && rule instanceof AbstractRule block
                    && (block.getLimitApp() == null || block.getLimitApp().isBlank())) {
                    block.setLimitApp(RuleConstant.LIMIT_APP_DEFAULT);
                }
                rules.add(rule);
            }
        }
        return digest(rules);
    }

    /** 按 SystemRuleManager 的行为拆分组合指标，同一指标取最小生效阈值，不修改本进程规则。 */
    private static Collection<SystemRule> systemRules(tools.jackson.databind.JsonNode array) {
        var result = new ArrayList<SystemRule>();
        for (String key : List.of("highestSystemLoad", "highestCpuUsage", "avgRt", "maxThread", "qps")) {
            array.values().stream().map(row -> row.path(key)).filter(tools.jackson.databind.JsonNode::isNumber)
                .filter(value -> value.asDouble() >= 0 && (!"highestCpuUsage".equals(key) || value.asDouble() <= 1))
                .min(java.util.Comparator.comparingDouble(value -> value.asDouble()))
                .ifPresent(value -> result.add(JSON.treeToValue(JSON.createObjectNode().set(key, value), SystemRule.class)));
        }
        return result;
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
    static String digest(Collection<?> rules) {
        String value = rules.stream().map(SentinelSnapshotEndpoint::canonical).sorted().collect(Collectors.joining(",", "[", "]"));
        return sha256(value);
    }

    /** 网关解析器在装载后写入临时参数序号，摘要只比较配置，不修改运行对象。 */
    private static String canonical(Object rule) {
        if ("com.alibaba.csp.sentinel.adapter.gateway.common.rule.GatewayFlowRule".equals(rule.getClass().getName())) {
            var tree = JSON.valueToTree(rule);
            if (tree.path("paramItem") instanceof tools.jackson.databind.node.ObjectNode param) {
                param.remove("index");
            }
            return JSON.writeValueAsString(tree);
        }
        return JSON.writeValueAsString(rule);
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
