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

import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import dev.macula.boot.starter.feign.config.ExternalFeignConfiguration;
import dev.macula.boot.starter.feign.external.ExternalOperation;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证应用声明与静态协议必须同时成立，拒绝响应注入或混用其他操作的模拟值。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelMockRegistryTest {
    static final URI URI_STOCK = URI.create("https://fixture.invalid/stock");
    private static final String OPERATION = "fixture.stock";
    private static final String RESOURCE = "http." + OPERATION;
    private static final String BINDING = "a".repeat(64);
    private static final Map<String, SentinelMockDocument.Field> FIELDS =
        Map.of("available", new SentinelMockDocument.Field("boolean", null, null, null));

    /**
     * 同一客户端中的写入和其他读方法均无权使用目标资源的模拟值。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "fixture", url = "https://fixture.invalid", configuration = ExternalFeignConfiguration.class)
    interface Api {
        /** 允许本次演示。 */
        @ExternalOperation(OPERATION)
        @GetMapping("/stock")
        String read();

        /** 其他固定操作。 */
        @ExternalOperation("fixture.another")
        @GetMapping("/another")
        String another();

        /** 固定主机，模板变量一一对应。 */
        @ExternalOperation("fixture.users")
        @GetMapping("/departments/{id}")
        JsonNode users(@PathVariable("id") String department);

        /** 路径和注解名称不一致。 */
        @ExternalOperation("fixture.wrong")
        @GetMapping("/departments/{id}")
        JsonNode wrong(@PathVariable("other") String department);

        /** 非只读方法。 */
        @ExternalOperation("fixture.write")
        @PostMapping("/stock")
        String write();
    }

    /**
     * 声明已有降级实现的客户端不可被额外的静态返回值接管。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "handled", url = "https://fixture.invalid", configuration = ExternalFeignConfiguration.class,
        fallbackFactory = Object.class)
    interface HandledApi {
        /** 模拟已有业务降级处理的 GET。 */
        @ExternalOperation("fixture.handled")
        @GetMapping("/handled")
        JsonNode read();
    }

    /**
     * 只读查询也可能使用 POST，只有查询客户端才接受该形式。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "queries", url = "https://fixture.invalid", configuration = ExternalFeignConfiguration.class)
    interface Queries {
        /** 使用旧版 GET 的文件。 */
        @ExternalOperation("fixture.users")
        @GetMapping("/users")
        JsonNode users();

        /** 验证查询名不参与降级返回值的筛选。 */
        @ExternalOperation("fixture.scopes")
        @GetMapping("/auth/scopes")
        JsonNode scopes();

        /** 只声明形参，测试不提供真实查询数据。 */
        @ExternalOperation("fixture.orders")
        @PostMapping("/orders/search")
        JsonNode orders(@RequestParam("cursor") String cursor, @RequestBody Map<String, ?> filter);
    }

    /** 整个只读接口按方法生成版本，不让旧入口或混有写操作的客户端取得相同能力。 */
    @Test
    void derivesQueriesWithoutIndividualBeans() throws Exception {
        var group = SentinelMockContract.jsonQueries(Queries.class);
        var registry = new SentinelMockRegistry(List.of(group));
        registry.install(BINDING, "[]");
        assertThat(registry.json("fixture.users")).isTrue();
        assertThat(registry.json("fixture.orders")).isTrue();
        assertThat(registry.snapshot().get("contracts").toString()).contains("version=v1", "version=query-post-v1");
        assertThatThrownBy(() -> SentinelMockContract.jsonQueries(HandledApi.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SentinelMockContract.jsonQueries(Api.class)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SentinelMockContract.feignJson(Queries.class.getMethod("users"), "query-post-v1"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SentinelMockContract.feignJson(Queries.class.getMethod("orders", String.class, Map.class), "v1"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new SentinelMockRegistry(List.of(group, jsonContract())).enabled()).isFalse();
    }

    /** 共用同一只读分页契约。 */
    static SentinelMockContract jsonContract() {
        try {
            return SentinelMockContract.feignJson(Api.class.getMethod("users", String.class), "v1");
        } catch (NoSuchMethodException invalid) {
            throw new AssertionError(invalid);
        }
    }

    /** 单独的 JSON 格式绑定完整摘要，不替换旧字段协议。 */
    static String jsonDocument(String response) {
        return """
            [{"resource":"http.fixture.users","version":"v1","format":"json","degradeDigest":"%s","response":%s}]
            """.formatted("b".repeat(64), response).trim();
    }

    /** 嵌套对象每次独立构造，响应字段不能伪造来源标记。 */
    @Test
    void checksStaticJsonAndCreatesIsolatedResponses() throws Exception {
        var contract = jsonContract();
        var method = Api.class.getMethod("users", String.class);
        var item = SentinelMockDocument.parse(jsonDocument("""
            {"code":0,"msg":"成功","data":{"items":[{"name":"研发"}],"has_more":false,"next":null}}
            """)).get(0);
        SentinelMockDocument.validate(item, contract.schema());
        var first = (JsonNode) contract.create(method, item.response());
        assertThat(SentinelMockContract.isMock(first)).isTrue();
        ((ObjectNode) first.at("/data/items/0")).put("name", "changed");
        var second = (JsonNode) contract.create(method, item.response());
        assertThat(second.at("/data/items/0/name").asString()).isEqualTo("研发");
        assertThat(SentinelMockContract.isMock(item.response())).isFalse();
        assertThat(contract.create(Api.class.getMethod("wrong", String.class), item.response())).isNull();
        assertThatThrownBy(() -> SentinelMockContract.feignJson(HandledApi.class.getMethod("read"), "v1"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SentinelMockContract.feignJson(Api.class.getMethod("wrong", String.class), "v1"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SentinelMockDocument.validate(item, new SentinelMockDocument.Schema(
            item.resource(), item.version(), SentinelMockDocument.FEIGN, FIELDS))).isInstanceOf(IllegalArgumentException.class);
    }

    /** 供应商的授权范围结构和正常提示语是普通 JSON 数据，无需已有调用或模板。 */
    @Test
    void acceptsScopeResponsesByContract() {
        var registry = new SentinelMockRegistry(List.of(SentinelMockContract.jsonQueries(Queries.class)));
        var content = jsonDocument("""
            {"errcode":0,"auth_org_scopes":{"authed_dept":[42]},"message":"authorization unavailable"}
            """).replace("fixture.users", "fixture.scopes");
        registry.install(BINDING, content);
        assertThat(registry.json("fixture.scopes")).isTrue();
        assertThat(registry.snapshot().get("jsonFormatVersion")).isEqualTo(2);
        var response = SentinelMockDocument.parse(content).get(0).response();
        assertThat(response.at("/auth_org_scopes/authed_dept/0").intValue()).isEqualTo(42);
        assertThat(response.path("message").asString()).isEqualTo("authorization unavailable");
    }

    /** 嵌套内容同样不得注入类型、动态表达式、敏感值或丢失精度的数字。 */
    @Test
    void rejectsUnsafeJson() {
        for (String invalid : List.of("[]", "{\"script\":1}", "{\"class\":1}", "{\"pwd\":1}", "{\"a\":1,\"a\":2}", "{\"data\":{\"access_token\":1}}",
            "{\"data\":{\"apiToken\":\"fixture\"}}", "{\"data\":{\"secret_key\":\"fixture\"}}",
            "{\"a\":{\"constructor\":1}}", "{\"__proto__\":{}}", "{\"a\":\"<script>\"}", "{\"a\":1.5}",
            "{\"a\":9007199254740992}", "{\"a\":[[[[]]]]}", "{\"a\":[" + "0,".repeat(64) + "0]}",
            "{\"a\":\"" + "a".repeat(257) + "\"}", "{\"a\":[" + ("\"" + "a".repeat(200) + "\",").repeat(42) + "0]}")) {
            assertThatThrownBy(() -> SentinelMockDocument.parse(jsonDocument(invalid))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    /** 供订阅与端点测试共用固定声明。 */
    static SentinelMockContract contract() {
        return SentinelMockContract.restClient(OPERATION, URI_STOCK, "v1", FIELDS);
    }

    /** 测试文档只声明布尔值，绑定完整熔断摘要。 */
    static String document(String digest) {
        return """
            [{"resource":"http.fixture.stock","version":"v1","degradeDigest":"%s","response":{"available":false}}]
            """.formatted(digest).trim();
    }

    /** 使用真实熔断器的异常数模式，避免依赖未指定的默认阈值。 */
    static DegradeRule rule() {
        var rule = new DegradeRule(RESOURCE);
        rule.setGrade(RuleConstant.DEGRADE_GRADE_EXCEPTION_COUNT);
        rule.setCount(1);
        rule.setMinRequestAmount(1);
        rule.setTimeWindow(1);
        rule.setStatIntervalMs(10000);
        return rule;
    }

    /** 额外字段、重复键、动态值和超限不得被宽松解析。 */
    @Test
    void rejectsUnboundedAndAmbiguousContent() {
        var text = document(BINDING);
        for (String invalid : List.of(text + "[]", text.replace("false", "true,\"available\":false"),
            text.replace("false", "\"https://example.invalid\""), text.replace("available", "token"),
            text.replace("false", "\"${payload}\""), text.replace("\"response\"", "\"x\":0,\"response\""),
            text.replace("fixture.stock", "fixture.login"), text.replace("false", "[[[[[[false]]]]]]"),
            text.replace("false", "null"), text.replace("false", "9007199254740992"), text.repeat(2),
            text.replace("}", ",\"@type\":\"Object\"}"), " ".repeat(65535) + "[]",
            "[" + text.substring(1, text.length() - 1) + "," + text.substring(1))) {
            assertThatThrownBy(() -> SentinelMockDocument.parse(invalid)).isInstanceOf(IllegalArgumentException.class)
                .hasNoCause().hasMessageNotContaining("payload");
        }
        assertThatThrownBy(() -> SentinelMockContract.restClient(OPERATION, URI.create("https://fixture.invalid/?id=x"), "v1", FIELDS))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SentinelMockContract.feign(Api.class.getMethod("write"), "v1", FIELDS, node -> "ok"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new SentinelMockRegistry(List.of(contract(), contract())).enabled()).isFalse();
        assertThat(SentinelMockDocument.reserved("orders-degrade-mocks")).isTrue();
        assertThat(SentinelMockDocument.reserved("orders-degrade-rules")).isFalse();
    }

    /** 只接受精确的字段集合、枚举值和整数范围。 */
    @Test
    void requiresExactContract() {
        var fields = Map.of("count", new SentinelMockDocument.Field("integer", 0L, 10L, null),
            "reason", new SentinelMockDocument.Field("string", null, null, List.of("暂无", "未知")));
        var schema = new SentinelMockDocument.Schema(RESOURCE, "v1", SentinelMockDocument.REST, fields);
        String text = document(BINDING).replace("\"available\":false", "\"count\":0,\"reason\":\"未知\"");
        var item = SentinelMockDocument.parse(text).get(0);
        SentinelMockDocument.validate(item, schema);
        assertThat(item.toString()).doesNotContain("未知");
        for (var invalid : List.of(text.replace("未知", "其他"), text.replace(":0,", ":11,"),
            text.replace(":0,", ":\"1\","), text.replace("v1", "v2"), text.replace("count", "quantity"))) {
            assertThatThrownBy(() -> SentinelMockDocument.validate(SentinelMockDocument.parse(invalid).get(0), schema))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    /** 正确方法、字段类型、目标地址和整份规则摘要缺一不可，撤销优先于在途转换。 */
    @Test
    void verifiesBindingsAndFailsClosed() throws Exception {
        var old = DegradeRuleManager.getRules();
        try {
            DegradeRuleManager.loadRules(List.of(rule()));
            String text = document(SentinelSnapshotEndpoint.digest(DegradeRuleManager.getRules()));
            var registry = new SentinelMockRegistry(List.of(contract()));
            registry.install(BINDING, text);
            assertThat(registry.rest(OPERATION, URI_STOCK)).isNotEmpty();
            assertThat(registry.rest(OPERATION, URI_STOCK.resolve("/else"))).isNull();
            var method = Api.class.getMethod("read");
            var feign = new SentinelMockRegistry(List.of(SentinelMockContract.feign(method, "v1", FIELDS, node -> "ok")));
            feign.install(BINDING, text);
            assertThat(feign.feign(OPERATION, method)).isEqualTo("ok");
            assertThat(feign.feign(OPERATION, Api.class.getMethod("another"))).isNull();
            assertThat(feign.rest(OPERATION, URI_STOCK)).isNull();
            var during = new AtomicReference<SentinelMockRegistry>();
            during.set(new SentinelMockRegistry(List.of(SentinelMockContract.feign(method, "v1", FIELDS, node -> {
                during.get().invalidate();
                return "revoked";
            }))));
            during.get().install(BINDING, text);
            assertThat(during.get().feign(OPERATION, method)).isNull();
            var wrong = new SentinelMockRegistry(List.of(SentinelMockContract.feign(method, "v1", FIELDS, node -> 42)));
            wrong.install(BINDING, text);
            assertThat(wrong.feign(OPERATION, method)).isNull();
            var changed = rule();
            changed.setTimeWindow(2);
            DegradeRuleManager.loadRules(List.of(changed));
            assertThat(registry.rest(OPERATION, URI_STOCK)).isNull();
            DegradeRuleManager.loadRules(List.of(rule()));
            assertThat(registry.rest(OPERATION, URI_STOCK)).isNotEmpty();
            for (var invalid : List.of("[]", text.replace("v1", "v2"), text.replace("false", "\"no\""), "invalid")) {
                registry.install(BINDING, text);
                registry.install(BINDING, invalid);
                assertThat(registry.rest(OPERATION, URI_STOCK)).isNull();
            }
        } finally {
            DegradeRuleManager.loadRules(old);
        }
    }
}
