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

/**
 * 提供网关签发下游 JWT 所用的 RSA 私钥。
 *
 * @author Macula
 * @since 5.0.21
 */
@FunctionalInterface
public interface SigningKeyProvider {
    /**
     * 从受信任的服务端来源加载签名私钥，加载失败时拒绝创建签名组件。
     *
     * @return 包含私钥的 RSA JWK
     */
    RSAKey loadSigningKey();
}
