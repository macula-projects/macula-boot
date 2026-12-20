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

package dev.macula.boot.starter.cloud.management;

import com.alibaba.druid.filter.FilterEventAdapter;
import com.alibaba.druid.pool.DruidDataSource;
import com.alibaba.druid.proxy.jdbc.ResultSetProxy;
import com.alibaba.druid.proxy.jdbc.StatementProxy;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.lang.ref.WeakReference;
import java.sql.Statement;
import java.util.Arrays;

/**
 * 按 Druid 数据源 Bean 名采集连接池状态和语句执行，不读取连接地址或 SQL 参数。
 *
 * @author Macula
 * @since 6.1.0
 */
final class DruidDependencyCollector implements BeanPostProcessor {

    private static final String KIND = "DATABASE";
    private final ObjectProvider<DependencyRegistry> registries;

    /** 等到初始化具体数据源时再解析注册表，避免后置处理器过早创建业务 Bean。 */
    DruidDependencyCollector(ObjectProvider<DependencyRegistry> registries) {
        this.registries = registries;
    }

    /**
     * 在 Druid 初始化物理连接前追加事件过滤器，保留已有过滤器顺序。
     * 快照只读取池内存状态，不能为采样另借连接。
     */
    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof DruidDataSource pool && DependencyRegistry.validName(beanName)) {
            try {
                if (pool.getProxyFilters().stream().noneMatch(ExecutionFilter.class::isInstance)) {
                    var registry = registries.getObject();
                    registry.declare(KIND, beanName, "", "CONFIGURED");
                    var reference = new WeakReference<>(pool);
                    registry.refreshOnSnapshot(() -> {
                        var current = reference.get();
                        if (current != null && !current.isClosed()) {
                            // 连接池按需扩容，上限减活跃数包含尚未建立的连接。
                            var details = new DependencySnapshot.Pool(current.getPoolingCount(), current.getActivePeak(),
                                current.getNotEmptyWaitMillis());
                            registry.pool(beanName, current.getActiveCount(), current.getMaxActive(),
                                current.getWaitThreadCount(), details);
                        }
                    });
                    pool.getProxyFilters().add(new ExecutionFilter(registry, beanName));
                }
            } catch (RuntimeException ignored) {
                // 自定义注册表或过滤器链拒绝安装时，数据源仍按原配置初始化。
            }
        }
        return bean;
    }

    /**
     * 仅在 Druid 存在时加载过滤器实现。
     *
     * @since 6.1.0
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({DruidDataSource.class, FilterEventAdapter.class})
    static class Registration {
        /** 在单例数据源初始化前完成注册，允许使用方替换采集器。 */
        @Bean
        @ConditionalOnMissingBean
        static DruidDependencyCollector druidDependencyCollector(ObjectProvider<DependencyRegistry> registries) {
            return new DruidDependencyCollector(registries);
        }
    }

    /**
     * Druid 将普通和预编译语句汇入同一组事件，批处理按一次 executeBatch 计量。
     *
     * @since 6.1.0
     */
    private static final class ExecutionFilter extends FilterEventAdapter {
        private static final String STARTED = ExecutionFilter.class.getName() + ".started";
        private final DependencyRegistry registry;
        private final String alias;

        /** 过滤器仅属于当前池，不在数据源间共享。 */
        private ExecutionFilter(DependencyRegistry registry, String alias) {
            this.registry = registry;
            this.alias = alias;
        }

        /**
         * 只保留凭据处理后的语句和计时起点。
         *
         * @since 6.1.0
         */
        private record Execution(String template, long started) {
        }

        /** 先处理语句再计时，排除解析开销，批处理不读取各条参数。 */
        private void start(StatementProxy statement, String sql) {
            try {
                String template = sql == null ? "BATCH" : SqlTemplate.of(sql);
                statement.putAttribute(STARTED, new Execution(template, System.nanoTime()));
            } catch (RuntimeException | LinkageError ignored) {
                // 观测回调不能中断 SQL 执行。
            }
        }

        /** 清除本次计时，无论统计是否成功都保留 JDBC 原始返回值或异常。 */
        private void finish(StatementProxy statement, boolean failed) {
            try {
                if (statement.getAttributes().remove(STARTED) instanceof Execution execution) {
                    long elapsed = System.nanoTime() - execution.started();
                    registry.record(KIND, alias, "", elapsed, failed);
                    registry.operation(KIND, alias, execution.template(), elapsed, failed);
                }
            } catch (RuntimeException ignored) {
                // 不能将计量故障作为数据库访问失败传播。
            }
        }

        /** 记录 execute 的起点。 */
        @Override
        protected void statementExecuteBefore(StatementProxy statement, String sql) {
            start(statement, sql);
        }

        /** 返回值仅指示首个结果类型，不能作为成功与否的判断条件。 */
        @Override
        protected void statementExecuteAfter(StatementProxy statement, String sql, boolean result) {
            finish(statement, false);
        }

        /** 记录查询起点。 */
        @Override
        protected void statementExecuteQueryBefore(StatementProxy statement, String sql) {
            start(statement, sql);
        }

        /** 查询耗时以拿到结果集为止，不遍历结果。 */
        @Override
        protected void statementExecuteQueryAfter(StatementProxy statement, String sql, ResultSetProxy resultSet) {
            finish(statement, false);
        }

        /** 记录更新起点。 */
        @Override
        protected void statementExecuteUpdateBefore(StatementProxy statement, String sql) {
            start(statement, sql);
        }

        /** 更新行数为零也属于成功。 */
        @Override
        protected void statementExecuteUpdateAfter(StatementProxy statement, String sql, int updateCount) {
            finish(statement, false);
        }

        /** 批量语句只在提交执行时计时。 */
        @Override
        protected void statementExecuteBatchBefore(StatementProxy statement) {
            start(statement, null);
        }

        /** 驱动可通过执行状态返回单项失败。 */
        @Override
        protected void statementExecuteBatchAfter(StatementProxy statement, int[] result) {
            finish(statement, result != null && Arrays.stream(result).anyMatch(status -> status == Statement.EXECUTE_FAILED));
        }

        /** 各类执行异常共用终态，不从异常对象读取 SQL 或错误消息。 */
        @Override
        protected void statement_executeErrorAfter(StatementProxy statement, String sql, Throwable error) {
            finish(statement, true);
        }
    }
}
