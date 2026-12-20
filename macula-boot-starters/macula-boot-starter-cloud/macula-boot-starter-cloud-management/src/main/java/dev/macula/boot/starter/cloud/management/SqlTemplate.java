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

import com.alibaba.druid.DbType;
import com.alibaba.druid.sql.SQLUtils;
import com.alibaba.druid.sql.ast.SQLExpr;
import com.alibaba.druid.sql.ast.SQLName;
import com.alibaba.druid.sql.ast.SQLObject;
import com.alibaba.druid.sql.ast.expr.SQLBetweenExpr;
import com.alibaba.druid.sql.ast.expr.SQLBinaryOpExpr;
import com.alibaba.druid.sql.ast.expr.SQLBinaryOperator;
import com.alibaba.druid.sql.ast.expr.SQLCharExpr;
import com.alibaba.druid.sql.ast.expr.SQLInListExpr;
import com.alibaba.druid.sql.ast.expr.SQLNullExpr;
import com.alibaba.druid.sql.ast.expr.SQLNumericLiteralExpr;
import com.alibaba.druid.sql.ast.expr.SQLTextLiteralExpr;
import com.alibaba.druid.sql.ast.expr.SQLVariantRefExpr;
import com.alibaba.druid.sql.ast.statement.SQLAssignItem;
import com.alibaba.druid.sql.ast.statement.SQLDeleteStatement;
import com.alibaba.druid.sql.ast.statement.SQLInsertStatement;
import com.alibaba.druid.sql.ast.statement.SQLReplaceStatement;
import com.alibaba.druid.sql.ast.statement.SQLSelect;
import com.alibaba.druid.sql.ast.statement.SQLSelectItem;
import com.alibaba.druid.sql.ast.statement.SQLSelectQuery;
import com.alibaba.druid.sql.ast.statement.SQLSelectQueryBlock;
import com.alibaba.druid.sql.ast.statement.SQLSelectStatement;
import com.alibaba.druid.sql.ast.statement.SQLSetStatement;
import com.alibaba.druid.sql.ast.statement.SQLUnionQuery;
import com.alibaba.druid.sql.ast.statement.SQLUpdateSetItem;
import com.alibaba.druid.sql.ast.statement.SQLUpdateStatement;
import com.alibaba.druid.sql.dialect.mysql.visitor.MySqlASTVisitorAdapter;
import com.alibaba.druid.sql.parser.SQLParserFeature;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 从 JDBC 的单条语句生成可读 SQL。只访问语法树，不访问预编译参数或数据库元数据。
 *
 * @author Macula
 * @since 6.1.0
 */
final class SqlTemplate {

    private static final Set<String> VERBS = Set.of("SELECT", "UPDATE", "DELETE", "INSERT", "REPLACE", "SET", "WITH");
    private static final int MAX_DEPTH = 48;

    /** 无状态的采集与复核入口。 */
    private SqlTemplate() {
    }

    /** 只输出已遍历的单条语句。解析失败时仅保留类型和原因，禁止输出原文与异常消息。 */
    static String of(String sql) {
        if (sql == null || sql.isBlank()) {
            return "OTHER [UNPARSED]";
        }
        int end = 0;
        while (end < sql.length() && end < 8 && Character.isLetter(sql.charAt(end))) {
            end++;
        }
        String verb = sql.substring(0, end).toUpperCase(Locale.ROOT);
        String kind = VERBS.contains(verb) ? verb : "OTHER";
        if (sql.length() > OperationStatistics.MAX_LENGTH) {
            return kind + " [TOO_LONG]";
        }
        try {
            var statement = SQLUtils.parseSingleStatement(sql, DbType.mysql, SQLParserFeature.SkipComments);
            if (!(statement instanceof SQLSelectStatement || statement instanceof SQLInsertStatement
                || statement instanceof SQLUpdateStatement || statement instanceof SQLDeleteStatement
                || statement instanceof SQLReplaceStatement || statement instanceof SQLSetStatement)) {
                return kind + " [UNSUPPORTED]";
            }
            statement.setHeadHints(null);
            statement.accept(new MaskingVisitor());
            String text = SQLUtils.toSQLString(statement, DbType.mysql, new SQLUtils.FormatOption(true, false));
            if (text.length() > OperationStatistics.MAX_LENGTH) {
                return kind + " [TOO_LONG]";
            }
            if (text.contains("/*") || !OperationStatistics.readable(text)) {
                return kind + " [UNPARSED]";
            }
            return text;
        } catch (RuntimeException | StackOverflowError ignored) {
            return kind + " [UNPARSED]";
        }
    }

    /**
     * 按字段关系处理字面量，支持表别名、子查询和无实体映射的 JDBC 调用。
     *
     * @since 6.1.0
     */
    private static final class MaskingVisitor extends MySqlASTVisitorAdapter {

        private int depth;

        /** 在序列化前覆盖各类赋值和比较节点，限制异常深度。 */
        @Override
        public void preVisit(SQLObject node) {
            if (++depth > MAX_DEPTH) {
                throw new IllegalArgumentException("SQL nesting");
            }
            if (node instanceof SQLBinaryOpExpr binary
                && (binary.getOperator().isRelational() || binary.getOperator() == SQLBinaryOperator.Equality)) {
                if (sensitive(binary.getLeft())) {
                    binary.setRight(mask(binary.getRight()));
                } else if (sensitive(binary.getRight())) {
                    binary.setLeft(mask(binary.getLeft()));
                }
            } else if (node instanceof SQLUpdateSetItem set && sensitive(set.getColumn())) {
                set.setValue(mask(set.getValue()));
            } else if (node instanceof SQLAssignItem set && sensitive(set.getTarget())) {
                set.setValue(mask(set.getValue()));
            } else if (node instanceof SQLSelectItem item && OperationCredentialMask.credential(item.getAlias())) {
                item.setExpr(mask(item.getExpr()));
            } else if (node instanceof SQLInListExpr list && sensitive(list.getExpr())) {
                list.getTargetList().replaceAll(MaskingVisitor::mask);
            } else if (node instanceof SQLBetweenExpr between && sensitive(between.getTestExpr())) {
                between.setBeginExpr(mask(between.getBeginExpr()));
                between.setEndExpr(mask(between.getEndExpr()));
            } else if (node instanceof SQLInsertStatement insert) {
                values(insert.getColumns(), insert.getValuesList(), insert.getQuery());
            } else if (node instanceof SQLReplaceStatement replace) {
                values(replace.getColumns(), replace.getValuesList(),
                    replace.getQuery() == null ? null : replace.getQuery().getSubQuery());
            } else if (node instanceof SQLTextLiteralExpr literal && literal.getText() != null) {
                literal.setText(OperationCredentialMask.inline(literal.getText()));
            }
        }

        /** 离开节点时恢复当前路径深度。 */
        @Override
        public void postVisit(SQLObject node) {
            depth--;
        }

        /** 只按字段名判断，表名和普通字段不触发遮盖。 */
        private static boolean sensitive(SQLExpr expr) {
            if (expr instanceof SQLName name) {
                return OperationCredentialMask.credential(name.getSimpleName());
            }
            return expr instanceof SQLVariantRefExpr variable
                && OperationCredentialMask.credential(variable.getName().replace("@", ""));
        }

        /** 列清单同时约束每个 VALUES 行和 INSERT SELECT 的投影。 */
        private static void values(List<SQLExpr> columns, List<SQLInsertStatement.ValuesClause> rows, SQLSelect query) {
            for (int i = 0; i < columns.size(); i++) {
                if (!sensitive(columns.get(i))) {
                    continue;
                }
                for (var row : rows) {
                    var expressions = row.getValues();
                    expressions.set(i, mask(expressions.get(i)));
                }
                if (query != null) {
                    projection(query.getQuery(), i);
                }
            }
        }

        /** 同步处理 UNION 的每个分支，无法确定位次时不返回该条 SQL。 */
        private static void projection(SQLSelectQuery query, int index) {
            if (query instanceof SQLUnionQuery union) {
                for (var branch : union.getRelations()) {
                    projection(branch, index);
                }
            } else if (query instanceof SQLSelectQueryBlock block) {
                var item = block.getSelectList().get(index);
                item.setExpr(mask(item.getExpr()));
            } else {
                throw new IllegalArgumentException("SQL projection");
            }
        }

        /** 保留占位符和列引用，凭据表达式无法拆分时只隐去该值。 */
        private static SQLExpr mask(SQLExpr expr) {
            if (expr instanceof SQLTextLiteralExpr text && text.getText() != null) {
                return new SQLCharExpr(OperationCredentialMask.middle(text.getText()));
            }
            if (expr instanceof SQLNumericLiteralExpr number) {
                return new SQLCharExpr(OperationCredentialMask.middle(number.getNumber().toString()));
            }
            if (expr instanceof SQLVariantRefExpr || expr instanceof SQLName || expr instanceof SQLNullExpr) {
                return expr;
            }
            return new SQLVariantRefExpr("?");
        }
    }
}
