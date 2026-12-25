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

package dev.macula.boot.starter.mp.test;

import dev.macula.boot.starter.crypto.annotation.CryptoField;
import dev.macula.boot.starter.crypto.config.CryptoProperties;
import dev.macula.boot.starter.crypto.core.CryptoContext;
import dev.macula.boot.starter.crypto.core.CryptoManager;
import dev.macula.boot.starter.mp.interceptor.MybatisDecryptInterceptor;
import org.apache.ibatis.plugin.Invocation;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 验证 MyBatis 结果中的空行不妨碍其他记录解密。
 *
 * @author Rain
 * @since 6.1.0
 */
class MybatisDecryptInterceptorTest {

    /** 标量查询可以返回整列 NULL，并保留原结果。 */
    @Test
    void keepsAllNullScalarResults() throws Throwable {
        var result = Arrays.asList((String) null, null);
        var invocation = mock(Invocation.class);
        var crypto = mock(CryptoManager.class);
        when(invocation.proceed()).thenReturn(result);

        assertThat(new MybatisDecryptInterceptor(crypto, new CryptoProperties()).intercept(invocation)).isSameAs(result);
        verifyNoInteractions(crypto);
    }

    /** 跳过列表中的空行，并继续解密后续实体。 */
    @Test
    void decryptsEntityAfterNullResult() throws Throwable {
        var row = new Credential();
        var result = Arrays.asList(null, row, null);
        var invocation = mock(Invocation.class);
        var crypto = mock(CryptoManager.class);
        var field = Credential.class.getDeclaredField("secret");
        field.setAccessible(true);
        when(invocation.proceed()).thenReturn(result);
        when(crypto.getFieldCache(Credential.class)).thenReturn(Set.of(field));
        when(crypto.decrypt(eq("cipher"), any(CryptoContext.class))).thenReturn("plain");

        assertThat(new MybatisDecryptInterceptor(crypto, new CryptoProperties()).intercept(invocation)).isSameAs(result);
        assertThat(row.secret).isEqualTo("plain");
    }

    /**
     * 测试用加密结果实体。
     *
     * @since 6.1.0
     */
    private static final class Credential {
        @CryptoField
        private String secret = "cipher";
    }
}
