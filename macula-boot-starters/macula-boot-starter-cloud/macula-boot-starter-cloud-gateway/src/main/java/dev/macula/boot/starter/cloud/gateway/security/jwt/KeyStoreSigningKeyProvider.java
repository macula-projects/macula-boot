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
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ResourceLoader;

import java.io.InputStream;
import java.security.KeyStore;
import java.util.Arrays;

/**
 * 从网关配置指定的本地 KeyStore 加载 RSA 签名私钥。
 *
 * @since 5.0.21
 */
@Slf4j
public final class KeyStoreSigningKeyProvider implements SigningKeyProvider {

    private final GatewayProperties.Jwt jwt;
    private final ResourceLoader resources;

    public KeyStoreSigningKeyProvider(GatewayProperties.Jwt jwt, ResourceLoader resources) {
        this.jwt = jwt;
        this.resources = resources;
    }

    @Override
    public RSAKey loadSigningKey() {
        String location = jwt.getKeyStore();
        String password = jwt.getKeyStorePassword();
        if (location == null || !(location.startsWith("classpath:") || location.startsWith("file:"))) {
            throw new IllegalStateException("JWT KeyStore 仅支持 file 或 classpath 资源");
        }
        if (password == null || jwt.getKeyAlias() == null || jwt.getKeyAlias().trim().isEmpty()) {
            throw new IllegalStateException("JWT KeyStore 配置不完整");
        }
        char[] storePassword = password.toCharArray();
        char[] keyPassword = jwt.getKeyPassword() == null ? storePassword.clone() : jwt.getKeyPassword().toCharArray();
        try (InputStream input = resources.getResource(location).getInputStream()) {
            KeyStore store = KeyStore.getInstance(jwt.getKeyStoreType());
            store.load(input, storePassword);
            RSAKey key = RSAKey.load(store, jwt.getKeyAlias(), keyPassword);
            if (key == null || !key.isPrivate()) {
                throw new IllegalStateException("JWT KeyStore 必须包含 RSA 私钥");
            }
            if (GatewayProperties.Jwt.DEFAULT_KEY_STORE_PASSWORD.equals(password)) {
                log.warn("网关 JWT KeyStore 正在使用默认密码，生产环境请配置独立密钥和密码");
            }
            return key;
        } catch (Exception exception) {
            // 不附带底层异常：Provider 或资源异常可能携带密码、路径中的凭据等配置值。
            throw new IllegalStateException("JWT KeyStore 加载失败，请检查资源、类型、密码和 RSA 私钥别名");
        } finally {
            Arrays.fill(storePassword, '\0');
            Arrays.fill(keyPassword, '\0');
        }
    }
}
