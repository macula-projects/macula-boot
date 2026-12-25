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

import com.alibaba.csp.sentinel.EntryType;
import com.alibaba.csp.sentinel.ResourceTypeConstants;
import com.alibaba.csp.sentinel.annotation.SentinelResource;
import com.alibaba.csp.sentinel.slotchain.StringResourceWrapper;
import dev.macula.boot.starter.cloud.alibaba.sentinel.SentinelResourceMetadata.Kind;
import dev.macula.boot.starter.feign.config.ExternalFeignConfiguration;
import dev.macula.boot.starter.feign.external.ExternalOperation;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 约束元数据发现的副作用和安全边界。
 *
 * @author Rain
 * @since 6.1.0
 */
class SentinelResourceIntrospectorTest {
    /** 仅有目录不证明保护器已绑定，禁止静态声明自动成为可预配目标。 */
    @Test
    void declarationsDoNotProveBinding() {
        var catalog = new SentinelResourceIntrospector();
        catalog.register(new SentinelResourceMetadata("stock", SentinelResourceMetadata.Kind.CUSTOM,
            "SentinelResource", null, null, null, List.of()));
        assertThat(catalog.candidates()).hasSize(1);
        assertThat(catalog.verifiedNames()).isEmpty();
    }

    /**
     * 只注册类型，不允许访问目标。
     * @since 6.1.0
     */
    @FeignClient(name = "inventory", path = "/api")
    interface Stock {
        /** 保留模板。 */
        @GetMapping("/stock/{sku}")
        String find();

        /** 排除查询参数。 */
        @GetMapping("/private?token=secret")
        String unsafe();
    }

    /** 显式声明参数索引，方法签名不参与推断。 */
    @SentinelResource("reserve")
    public void reserve(String sku, String order) {
        throw new AssertionError("No invocation");
    }

    /** 声明扫描不实例化 Feign 客户端，不接触业务参数。 */
    @Test
    void discoversRegisteredTemplatesWithoutInvocation() {
        var beans = new DefaultListableBeanFactory();
        var definition = new RootBeanDefinition();
        definition.setBeanClassName("org.springframework.cloud.openfeign.FeignClientFactoryBean");
        definition.setAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE, Stock.class);
        beans.registerBeanDefinition("inventory", definition);
        beans.registerSingleton("inventoryService", this);
        var metadata = new SentinelResourceMetadata("reserve", Kind.CUSTOM, "SphU", null, null, null, List.of(1));
        beans.registerSingleton("metadata", (SentinelResourceMetadataProvider) () -> List.of(metadata));
        var catalog = new SentinelResourceIntrospector(beans);
        assertThat(beans.containsSingleton("inventory")).isFalse();
        String key = "GET:http://inventory/api/stock/{sku}";
        assertThat(catalog.candidates()).extracting(SentinelResourceMetadata::name).containsExactlyInAnyOrder(key, "reserve");
        assertThat(catalog.describe(new StringResourceWrapper(key, EntryType.OUT), false).kind()).isEqualTo(Kind.OUTBOUND);
        assertThat(catalog.describe(new StringResourceWrapper(key, EntryType.IN), false).kind()).isEqualTo(Kind.UNKNOWN);
        var custom = new StringResourceWrapper("reserve", EntryType.OUT);
        assertThat(catalog.describe(custom, false)).isEqualTo(metadata);
        catalog.register(new SentinelResourceMetadata("reserve", Kind.INBOUND, "Web", null, null, null, List.of()));
        assertThat(catalog.describe(custom, false).kind()).isEqualTo(Kind.UNKNOWN);
    }

    /** 不透出物理目标、凭据、动态地址和非法索引，并标识未完整采集的目录。 */
    @Test
    void rejectsUnsafeAndBoundsCatalog() {
        var catalog = new SentinelResourceIntrospector();
        for (String name : List.of("GET:http://a:b@host/path", "/orders/123", "/abc?token=x", "GET:http://10.1.0.1/path",
            "GET:/users/00000000-0000-0000-0000-000000000001", "foo\nbar", "/../foo")) {
            assertThat(catalog.describe(new StringResourceWrapper(name, EntryType.OUT), false)).isNull();
        }
        catalog.register(new SentinelResourceMetadata("bad", Kind.CUSTOM, "SphU", null, null, null, List.of(-1)));
        assertThat(catalog.candidates()).isEmpty();
        for (int i = 0; i < 257; i++) {
            catalog.register(new SentinelResourceMetadata("resource" + i, Kind.CUSTOM, "SphU", null, null, null, List.of()));
        }
        assertThat(catalog.candidates()).hasSize(256);
        assertThat(catalog.truncated()).isTrue();
    }

    /** 业务描述符决定 gRPC 方向，双方共用一个方法时失去可编辑性。 */
    @Test
    void checksAdapterDirectionAndSignature() {
        var beans = new DefaultListableBeanFactory();
        var registry = new SentinelResourceIntrospector.Adapters();
        beans.registerSingleton("adapters", registry);
        var catalog = new SentinelResourceIntrospector(beans);
        String name = "stock.V1/Find";
        var request = new StringResourceWrapper(name, EntryType.OUT);
        assertThat(catalog.describe(request, false)).isNull();
        registry.declare(name, Kind.OUTBOUND, "gRPC");
        assertThat(catalog.describe(request, false).kind()).isEqualTo(Kind.OUTBOUND);
        assertThat(catalog.describe(new StringResourceWrapper(name, EntryType.IN), false).kind()).isEqualTo(Kind.UNKNOWN);
        registry.declare(name, Kind.INBOUND, "gRPC");
        assertThat(catalog.describe(request, false).kind()).isEqualTo(Kind.UNKNOWN);
        var http = new StringResourceWrapper("http.stock.read", EntryType.OUT, ResourceTypeConstants.COMMON_WEB);
        assertThat(catalog.describe(http, false).adapter()).isEqualTo("HTTP");
        assertThat(catalog.candidates()).isEmpty();
        for (String bad : List.of("stock.V1/Find?token=s", "stock/12", "stock.V1//read", "host:123/Read")) {
            assertThat(SentinelResourceMetadata.grpcMethod(bad)).isFalse();
        }
        for (String bad : List.of("a:read(java.lang.String,)", "a:read(x?secret)", "a:read(a/b)", "a:read(42)")) {
            assertThat(SentinelResourceMetadata.dubboResource("dubbo:provider:" + bad, true)).isFalse();
        }
    }

    /**
     * 声明应只暴露固定逻辑名，不得调用代理。
     *
     * @since 6.1.0
     */
    @FeignClient(name = "remote", url = "https://supplier.invalid", configuration = ExternalFeignConfiguration.class)
    interface Remote {
        /** 正常的声明。 */
        @GetMapping("/private")
        @ExternalOperation("remote.find")
        String find();

        /** 同一供应商不同路径共享原来的操作名。 */
        @GetMapping("/members/{id}")
        @ExternalOperation("remote.find")
        String byId();

        /** 非法操作名不可进入候选。 */
        @GetMapping("/unsafe")
        @ExternalOperation("remote.find?token=fixture")
        String unsafe();
    }

    /** 不允许动态请求携带路径，静态声明也不能泄露地址、查询串或路径实参。 */
    @Test
    void validatesExternalApis() {
        for (String path : List.of("https://supplier.invalid/user", "/x?token=test", "/member/345", "/a/../b", "//site")) {
            assertThat(new SentinelResourceMetadata.ExternalApi("HTTPS", "GET", path).validFor("ExternalFeign")).isFalse();
        }
        assertThat(new SentinelResourceMetadata.ExternalApi("HTTPS", "POST", "/users").validFor("RestClient")).isFalse();
        assertThat(new SentinelResourceMetadata.ExternalApi("FTP", "GET", null).validFor("RestClient")).isFalse();
        var registry = new SentinelResourceIntrospector.Adapters();
        var api = new SentinelResourceMetadata.ExternalApi("HTTPS", "POST", null);
        registry.declareHttp("sms.submit", "RestClient", api);
        registry.declareHttp("sms.submit", "RestClient", api);
        registry.declareHttp("sms.submit", "RestClient", new SentinelResourceMetadata.ExternalApi("HTTP", "GET", null));
        assertThat(registry.find("http.sms.submit").externalApis()).hasSize(2);
        registry.declareHttp("sms.submit", "RestClient");
        assertThat(registry.find("http.sms.submit").externalApis()).isEmpty();
    }

    /** 同名的声明、反向调用和不同客户端都不能冒充已验证的 HTTP 操作。 */
    @Test
    void onlyLabelsVerifiedClientOperations() {
        var beans = new DefaultListableBeanFactory();
        var registry = new SentinelResourceIntrospector.Adapters();
        beans.registerSingleton("resources", registry);
        var catalog = new SentinelResourceIntrospector(beans);
        registry.declareHttp("remote.read?token=fixture", "RestClient");
        assertThat(registry.find("http.remote.read?token=fixture")).isNull();
        String key = "http.remote.read";
        var node = new StringResourceWrapper(key, EntryType.OUT, ResourceTypeConstants.COMMON_WEB);
        registry.declareHttp("remote.read", "RestClient");
        registry.declareHttp("remote.read", "RestClient");
        assertThat(catalog.describe(node, false).adapter()).isEqualTo("RestClient");
        assertThat(catalog.describe(new StringResourceWrapper(key, EntryType.OUT), false).kind()).isEqualTo(Kind.UNKNOWN);
        var inbound = new StringResourceWrapper(key, EntryType.IN, ResourceTypeConstants.COMMON_WEB);
        assertThat(catalog.describe(inbound, false).kind()).isEqualTo(Kind.UNKNOWN);
        catalog.register(new SentinelResourceMetadata(key, Kind.OUTBOUND, "ExternalFeign", null, null, null, List.of()));
        assertThat(catalog.describe(node, false).kind()).isEqualTo(Kind.UNKNOWN);
        registry.declareHttp("remote.read", "JdkHttpClient");
        registry.declareHttp("remote.read", "RestClient");
        assertThat(registry.find(key).kind()).isEqualTo(Kind.UNKNOWN);
    }

    /** 只有显式注册且方向、类型一致的操作才可从声明转为已观测。 */
    @Test
    void discoversAndReconcilesExternalFeign() {
        var beans = new DefaultListableBeanFactory();
        var definition = new RootBeanDefinition();
        definition.setBeanClassName("org.springframework.cloud.openfeign.FeignClientFactoryBean");
        definition.setAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE, Remote.class);
        beans.registerBeanDefinition("remote", definition);
        var catalog = new SentinelResourceIntrospector(beans);
        assertThat(beans.containsSingleton("remote")).isFalse();
        String key = "http.remote.find";
        var expected = new SentinelResourceMetadata(key, Kind.OUTBOUND, "ExternalFeign", null, null, null, List.of(),
            List.of(new SentinelResourceMetadata.ExternalApi("HTTPS", "GET", "/members/{id}"),
                new SentinelResourceMetadata.ExternalApi("HTTPS", "GET", "/private")));
        assertThat(expected.toString()).doesNotContain("supplier.invalid", "fixture");
        assertThat(catalog.candidates()).containsExactly(expected);
        var outbound = new StringResourceWrapper(key, EntryType.OUT, ResourceTypeConstants.COMMON_WEB);
        assertThat(catalog.describe(outbound, false)).isEqualTo(expected);
        assertThat(catalog.describe(new StringResourceWrapper(key, EntryType.OUT), false).kind()).isEqualTo(Kind.UNKNOWN);
        var inbound = new StringResourceWrapper(key, EntryType.IN, ResourceTypeConstants.COMMON_WEB);
        assertThat(catalog.describe(inbound, false).kind()).isEqualTo(Kind.UNKNOWN);
        catalog.register(new SentinelResourceMetadata(key, Kind.CUSTOM, "Custom", null, null, null, List.of()));
        assertThat(catalog.describe(outbound, false).kind()).isEqualTo(Kind.UNKNOWN);
    }
}
