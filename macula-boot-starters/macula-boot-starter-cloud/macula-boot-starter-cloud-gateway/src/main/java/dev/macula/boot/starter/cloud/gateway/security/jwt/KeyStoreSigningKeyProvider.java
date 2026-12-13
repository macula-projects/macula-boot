/*
 * Copyright (c) 2023-2026 Macula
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

package dev.macula.boot.starter.cloud.gateway.security.jwt;

import com.nimbusds.jose.jwk.RSAKey;
import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import org.springframework.core.io.ResourceLoader;

import java.io.InputStream;
import java.security.KeyStore;
import java.util.Arrays;

/**
 * 从应用显式配置的本地 KeyStore 加载网关签名私钥。
 *
 * @author Macula
 * @since 6.1.0
 */
public final class KeyStoreSigningKeyProvider implements SigningKeyProvider {
    private final GatewayProperties.Jwt properties;
    private final ResourceLoader resources;

    /**
     * 使用应用配置和 Spring 资源加载器，资源位置仅来自服务端配置。
     *
     * @param properties 网关签名配置
     * @param resources 应用资源加载器
     */
    public KeyStoreSigningKeyProvider(GatewayProperties.Jwt properties, ResourceLoader resources) {
        this.properties = properties;
        this.resources = resources;
    }

    /**
     * 读取指定 RSA 私钥。配置错误时拒绝启动，异常消息不包含位置和密码。
     *
     * @return 包含私钥的 RSA JWK
     */
    @Override
    public RSAKey loadSigningKey() {
        String location = properties.getKeyStore();
        String password = properties.getKeyStorePassword();
        String alias = properties.getKeyAlias();
        if (location == null || location.isBlank() || password == null || password.isBlank()
                || alias == null || alias.isBlank()) {
            throw new IllegalStateException("JWT KeyStore 配置不完整，请配置资源、密码和 RSA 私钥别名");
        }
        if (!(location.startsWith("classpath:") || location.startsWith("file:"))) {
            throw new IllegalStateException("JWT KeyStore 仅支持 file 或 classpath 资源");
        }

        char[] storePassword = password.toCharArray();
        String entryPassword = properties.getKeyPassword();
        char[] keyPassword = entryPassword == null ? storePassword.clone() : entryPassword.toCharArray();
        try (InputStream input = resources.getResource(location).getInputStream()) {
            KeyStore store = KeyStore.getInstance(properties.getKeyStoreType());
            store.load(input, storePassword);
            RSAKey key = RSAKey.load(store, alias, keyPassword);
            if (key == null || !key.isPrivate()) {
                throw new IllegalStateException("JWT KeyStore 必须包含 RSA 私钥");
            }
            return key;
        } catch (Exception failure) {
            // 底层资源或 Provider 异常可能包含配置值。
            throw new IllegalStateException("JWT KeyStore 加载失败，请检查资源、类型、密码和 RSA 私钥别名");
        } finally {
            Arrays.fill(storePassword, '\0');
            Arrays.fill(keyPassword, '\0');
        }
    }
}
