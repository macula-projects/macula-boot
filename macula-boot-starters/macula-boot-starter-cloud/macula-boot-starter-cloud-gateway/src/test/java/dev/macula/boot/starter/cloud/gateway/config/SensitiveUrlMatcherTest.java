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

package dev.macula.boot.starter.cloud.gateway.config;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证敏感场景的默认行为和重叠匹配。
 *
 * @author Rain
 * @since 6.1.0
 */
class SensitiveUrlMatcherTest {
    /** 空配置与未命中路径不返回场景，重叠场景全部交给调用方。 */
    @Test
    void matchesAllScenesWithoutPickingOne() {
        var properties = new GatewayProperties();
        var matcher = new SensitiveUrlMatcher(properties);
        assertThat(matcher.match("/customer/mobile")).isEmpty();

        properties.getProtectUrls().setSensitive(Map.of(
            "mobile", List.of("/customer/*"),
            "realname", List.of("/**/mobile", "/realname/**")));
        assertThat(matcher.match("/customer/mobile"))
            .containsEntry("mobile", List.of("/customer/*"))
            .containsEntry("realname", List.of("/**/mobile"))
            .hasSize(2);
        assertThat(matcher.match("/profile")).isEmpty();
    }
}
