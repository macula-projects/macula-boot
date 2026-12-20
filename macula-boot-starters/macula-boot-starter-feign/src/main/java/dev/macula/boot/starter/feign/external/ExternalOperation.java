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

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 固定厂商契约的操作名与请求预算。操作名不得引用地址、租户、参数或凭据。
 *
 * @author Rain
 * @since 6.1.0
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ExternalOperation {

    /** 稳定的供应商和操作标识。 */
    String value();

    /** 建立连接的超时毫秒数。 */
    int connectMillis() default 5000;

    /** 每次读取的超时毫秒数。 */
    int readMillis() default 8000;

    /** 覆盖整个交换的毫秒预算，零表示只使用连接与读取超时。 */
    int deadlineMillis() default 0;

    /** 成功响应的字节上限，零沿用接口原有大小策略。 */
    int maxBytes() default 0;
}
