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

package dev.macula.boot.starter.cloud.gateway.filter;

import dev.macula.boot.starter.cloud.gateway.crypto.CryptoService;

/**
 * 统一业务接口与清单端点的响应数据加密协议。
 *
 * @author Macula
 * @since 6.1.0
 */
final class CryptoResponseData {

    /** 阻止实例化静态加密工具。 */
    private CryptoResponseData() {
    }

    /**
     * 将响应中的非空数据值按业务加密协议转换为密文。
     *
     * @param cryptoService 现有加密服务
     * @param data 文本或已序列化的 JSON 数据值
     * @param sm4Key 解封后的 SM4 密钥
     * @return 加密后的数据值
     */
    static String encrypt(CryptoService cryptoService, Object data, String sm4Key) {
        return cryptoService.encrypt(data.toString(), sm4Key);
    }
}
