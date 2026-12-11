/*
 * Copyright (c) 2023 Macula
 *   macula.dev, China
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

import cn.hutool.json.JSONUtil;
import dev.macula.boot.result.ApiResultCode;
import dev.macula.boot.result.Result;
import dev.macula.boot.starter.cloud.gateway.config.GatewayProperties;
import dev.macula.boot.starter.cloud.gateway.constants.GatewayConstants;
import dev.macula.boot.starter.cloud.gateway.crypto.CryptoService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.CorsProcessor;
import org.springframework.web.cors.reactive.CorsUtils;
import org.springframework.web.cors.reactive.DefaultCorsProcessor;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

/**
 * 提供加密 URL 清单和公钥，并在返回配置前校验跨域请求。
 *
 * @author rain
 * @since 2023/3/23 17:33
 */
@RequiredArgsConstructor
public class ProtectUrlsEndpointFilter implements WebFilter, Ordered, AutoCloseable {
    private static final String SM4_ALGORITHM = "SM4";
    private static final int CRYPTO_QUEUE_CAPACITY = 32;
    private static final int CRYPTO_WORKER_IDLE_SECONDS = 60;

    private final CryptoService cryptoService;
    private final GatewayProperties properties;
    private final CorsConfigurationSource corsConfigurationSource;
    // SM2 实现可能串行访问私钥引擎，用专有单线程和有界队列隔离公开端点。
    private final Scheduler metadataCrypto = Schedulers.newBoundedElastic(1, CRYPTO_QUEUE_CAPACITY,
        "gateway-metadata-crypto", CRYPTO_WORKER_IDLE_SECONDS, true);
    private CorsProcessor corsProcessor = new DefaultCorsProcessor();

    /**
     * 处理保护配置端点；跨域拒绝和预检在读取配置、生成正文前结束。
     *
     * @param exchange 当前请求与响应
     * @param chain 后续过滤器链
     * @return 响应完成信号
     */
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        ServerHttpResponse response = exchange.getResponse();

        String path = request.getURI().getPath();

        boolean urlsEndpoint = path.endsWith(GatewayConstants.PROTECT_URLS_ENDPOINT);
        if (!urlsEndpoint && !path.endsWith(GatewayConstants.PROTECT_KEY_ENDPOINT)) {
            return chain.filter(exchange);
        }
        if (urlsEndpoint) {
            // 同一 URL 可能返回明文或使用不同客户端密钥的密文。
            response.getHeaders().setCacheControl(CacheControl.noStore());
        }
        // 本过滤器早于 Security 执行，跨域拒绝和预检不得读取清单或执行密钥运算。
        if (corsConfigurationSource != null && !corsProcessor.process(
            corsConfigurationSource.getCorsConfiguration(exchange), exchange)) {
            return response.setComplete();
        }
        if (CorsUtils.isPreFlightRequest(request)) {
            return response.setComplete();
        }
        if (urlsEndpoint) {
            return protectUrls(request.getHeaders()).flatMap(result -> writeResult(response, result));
        }
        return writeResult(response, Result.success(cryptoService.getSm2PublicKey()));
    }

    /**
     * 统一写出清单、公钥及业务错误，保留端点设置的缓存头。
     *
     * @param response 当前响应
     * @param result 待序列化的结果
     * @return 响应完成信号
     */
    private Mono<Void> writeResult(ServerHttpResponse response, Result<?> result) {
        byte[] bytes = JSONUtil.toJsonStr(result).getBytes(StandardCharsets.UTF_8);
        response.setStatusCode(HttpStatus.OK);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getHeaders().setContentLength(bytes.length);
        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }

    /**
     * 生成清单响应。客户端尝试使用加密协议后，任何失败都只返回业务错误。
     *
     * @param headers 当前请求头
     * @return 兼容明文、异步密文或无清单正文的错误
     */
    private Mono<Result<?>> protectUrls(HttpHeaders headers) {
        GatewayProperties.ProtectUrl urls = properties.getProtectUrls();
        String wrappedKey = headers.getFirst(GatewayConstants.SM4_KEY);
        String symAlg = headers.getFirst(GatewayConstants.SYM_ALG);
        boolean legacy = wrappedKey == null && symAlg == null;
        if (legacy && urls.isForceCrypto()) {
            return Mono.just(Result.failed(ApiResultCode.API_CRYPTO_KEY_NOT_EXIST));
        }
        // 拒绝重复头，包括代理合并成单个逗号分隔值的情况。
        if (!legacy && (wrappedKey == null || wrappedKey.trim().isEmpty() || wrappedKey.contains(",")
            || !SM4_ALGORITHM.equals(symAlg) || headers.getOrEmpty(GatewayConstants.SM4_KEY).size() > 1
            || headers.getOrEmpty(GatewayConstants.SYM_ALG).size() > 1)) {
            return Mono.just(Result.failed(ApiResultCode.API_CRYPTO_ERROR));
        }

        // 仅投影客户端签名和加密所需的路径，敏感场景规则由网关内部使用。
        Map<String, Object> clientUrls = new LinkedHashMap<String, Object>();
        clientUrls.put("crypto", urls.getCrypto());
        clientUrls.put("sign", urls.getSign());
        if (legacy) {
            return Mono.just(Result.success(clientUrls));
        }
        return Mono.<Result<?>>fromCallable(() -> encryptUrls(clientUrls, wrappedKey))
            .subscribeOn(metadataCrypto)
            .onErrorReturn(RejectedExecutionException.class, Result.failed(ApiResultCode.API_CRYPTO_ERROR));
    }

    /**
     * 在独立工作线程上完成密钥解封和响应加密。
     *
     * @param clientUrls 客户端可见的清单
     * @param wrappedKey 客户端封装的 SM4 密钥
     * @return 密文或无清单正文的错误
     */
    private Result<?> encryptUrls(Map<String, Object> clientUrls, String wrappedKey) {
        try {
            String sm4Key = cryptoService.decryptSm4Key(wrappedKey);
            if (sm4Key == null || !sm4Key.matches("[0-9a-fA-F]{32}")) {
                return Result.failed(ApiResultCode.API_CRYPTO_ERROR);
            }
            String encrypted = cryptoService.encrypt(JSONUtil.toJsonStr(clientUrls), sm4Key);
            if (encrypted == null || encrypted.trim().isEmpty()) {
                return Result.failed(ApiResultCode.API_CRYPTO_ERROR);
            }
            return Result.success(encrypted);
        } catch (RuntimeException ex) {
            // 对公开端点隐藏底层密钥解封与加密错误细节。
            return Result.failed(ApiResultCode.API_CRYPTO_ERROR);
        }
    }

    /** Gateway 停止时释放清单加密线程及排队任务。 */
    @Override
    public void close() {
        metadataCrypto.dispose();
    }

    /**
     * 保持保护配置端点在安全链及路由处理前执行的顺序。
     *
     * @return 端点过滤顺序
     */
    @Override
    public int getOrder() {
        return Integer.MIN_VALUE + 300;
    }
}
