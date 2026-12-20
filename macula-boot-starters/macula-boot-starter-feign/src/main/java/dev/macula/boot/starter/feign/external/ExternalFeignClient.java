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

package dev.macula.boot.starter.feign.external;

import dev.macula.boot.starter.feign.external.ExternalFeignException.Reason;
import feign.Client;
import feign.Request;
import feign.Response;
import okhttp3.OkHttpClient;
import org.springframework.cloud.openfeign.FeignClient;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/**
 * 只向接口声明的 HTTPS 站点发送一次请求。连接池属于第三方客户端，不共享内部传输配置。
 *
 * @author Rain
 * @since 6.1.0
 */
public final class ExternalFeignClient implements Client {
    private static final Pattern OPERATION = Pattern.compile("[a-zA-Z][\\w-]{0,47}(?:[.][a-zA-Z][\\w-]{0,47}){1,3}");
    private static final int MAX_ERROR_BYTES = 65536;
    private final OkHttpClient transport;
    private final ExternalFeignException.Diagnostics diagnostics;
    private final Map<Method, Client> clients = new ConcurrentHashMap<>();

    /** 传入专用连接池和应用的安全诊断投影。 */
    public ExternalFeignClient(OkHttpClient transport, ExternalFeignException.Diagnostics diagnostics) {
        this.transport = transport;
        this.diagnostics = diagnostics;
    }

    /** 声明发现和实际调用共用相同的长度和字符限制。 */
    public static boolean validOperation(String value) {
        return value != null && value.length() <= 160 && OPERATION.matcher(value).matches();
    }

    /** 运行期再次核验目标，拒绝动态替换站点、凭据型 URL 和重定向。 */
    @Override
    public Response execute(Request request, Request.Options ignored) {
        var metadata = request.requestTemplate().methodMetadata();
        var declared = metadata.targetType().getAnnotation(FeignClient.class);
        var method = metadata.method();
        var operation = method.getAnnotation(ExternalOperation.class);
        if (operation == null || declared == null || metadata.urlIndex() != null || metadata.headerMapIndex() != null
            || !sameOrigin(declared.url(), request.url())) {
            throw new ExternalFeignException(Reason.REJECTED);
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new ExternalFeignException(Reason.INTERRUPTED);
        }
        var client = clients.computeIfAbsent(method, key -> transport(operation));
        var options = new Request.Options(operation.connectMillis(), TimeUnit.MILLISECONDS,
            operation.readMillis(), TimeUnit.MILLISECONDS, false);
        try (var response = client.execute(request, options)) {
            boolean success = response.status() >= 200 && response.status() < 300;
            int limit = operation.maxBytes();
            if (!success && (limit == 0 || limit > MAX_ERROR_BYTES)) {
                limit = MAX_ERROR_BYTES;
            }
            byte[] bytes = read(response, limit, success);
            if (!success) {
                throw new ExternalFeignException.Status(response.status(), project(operation.value(), bytes));
            }
            return response.toBuilder().body(bytes).build();
        } catch (InterruptedIOException ex) {
            throw new ExternalFeignException(Thread.currentThread().isInterrupted() ? Reason.INTERRUPTED : Reason.TIMEOUT);
        } catch (IOException ignoredFailure) {
            // Feign 默认会把 URL 拼入 IOException 对应的异常消息。
            throw new ExternalFeignException(Reason.UNAVAILABLE);
        }
    }

    /** 只接受固定 HTTPS 域名和等价的显式端口，不从业务参数解析目标。 */
    private boolean sameOrigin(String fixed, String url) {
        URI origin = URI.create(fixed);
        URI actual = URI.create(url);
        return "https".equalsIgnoreCase(origin.getScheme()) && "https".equalsIgnoreCase(actual.getScheme())
            && origin.getHost() != null && origin.getHost().equalsIgnoreCase(actual.getHost())
            && origin.getPort() == actual.getPort() && origin.getRawUserInfo() == null && actual.getRawUserInfo() == null
            && origin.getRawQuery() == null && origin.getRawFragment() == null && actual.getRawFragment() == null;
    }

    /** 保留每个方法的传输预算，阻止 OkHttp 因 503 或连接复用而重发一次性授权码。 */
    private Client transport(ExternalOperation operation) {
        var dedicated = transport.newBuilder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).connectTimeout(operation.connectMillis(), TimeUnit.MILLISECONDS)
            .readTimeout(operation.readMillis(), TimeUnit.MILLISECONDS)
            .callTimeout(operation.deadlineMillis(), TimeUnit.MILLISECONDS)
            .addInterceptor(chain -> chain.proceed(chain.request().newBuilder()
                .tag(AtomicBoolean.class, new AtomicBoolean()).build()))
            .addNetworkInterceptor(chain -> {
                var sent = chain.request().tag(AtomicBoolean.class);
                if (sent == null || !sent.compareAndSet(false, true)) {
                    throw new IOException("Duplicate external request");
                }
                var response = chain.proceed(chain.request());
                return response.code() == 503 ? response.newBuilder().removeHeader("Retry-After").build() : response;
            }).build();
        return new feign.okhttp.OkHttpClient(dedicated);
    }

    /** 多读一个字节判断超限。失败正文过大时舍弃诊断，保留原状态供调用方及熔断器分类。 */
    private byte[] read(Response response, int limit, boolean success) throws IOException {
        if (response.body() == null) {
            return new byte[0];
        }
        var stream = response.body().asInputStream();
        if (limit == 0) {
            return stream.readAllBytes();
        }
        byte[] bytes = stream.readNBytes(limit + 1);
        if (bytes.length > limit) {
            if (!success) {
                throw new ExternalFeignException.Status(response.status(), "");
            }
            throw new ExternalFeignException(Reason.TOO_LARGE);
        }
        return bytes;
    }

    /** 诊断失败不能改变 HTTP 状态分类。 */
    private String project(String operation, byte[] bytes) {
        try {
            return diagnostics.project(operation, bytes);
        } catch (RuntimeException ignored) {
            return "";
        }
    }
}
