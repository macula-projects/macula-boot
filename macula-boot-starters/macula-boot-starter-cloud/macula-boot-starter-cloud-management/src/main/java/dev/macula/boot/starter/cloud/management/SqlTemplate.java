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
import com.alibaba.druid.sql.ast.expr.SQLCastExpr;
import com.alibaba.druid.sql.ast.expr.SQLCharExpr;
import com.alibaba.druid.sql.ast.expr.SQLInListExpr;
import com.alibaba.druid.sql.ast.expr.SQLInSubQueryExpr;
import com.alibaba.druid.sql.ast.expr.SQLListExpr;
import com.alibaba.druid.sql.ast.expr.SQLMethodInvokeExpr;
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
            } else if (node instanceof SQLInListExpr list) {
                maskIn(list.getExpr(), list.getTargetList(), null);
            } else if (node instanceof SQLInSubQueryExpr subquery) {
                maskIn(subquery.getExpr(), List.of(), subquery.getSubQuery());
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

        /** 只按字段名判断，函数和类型转换不能丢失参数中的凭据字段。 */
        private static boolean sensitive(SQLExpr expr) {
            if (expr instanceof SQLName name) {
                return OperationCredentialMask.credential(name.getSimpleName());
            }
            if (expr instanceof SQLMethodInvokeExpr function) {
                // 内置长度函数只返回长度，掩盖阈值会把不同条件合并成同一条统计。
                if (function.getOwner() == null && switch (function.getMethodName().toUpperCase(Locale.ROOT)) {
                    case "LENGTH", "CHAR_LENGTH", "CHARACTER_LENGTH", "OCTET_LENGTH", "BIT_LENGTH" -> true;
                    default -> false;
                }) {
                    return false;
                }
                return function.getArguments().stream().anyMatch(MaskingVisitor::sensitive);
            }
            if (expr instanceof SQLCastExpr cast) {
                return sensitive(cast.getExpr());
            }
            return expr instanceof SQLVariantRefExpr variable
                && OperationCredentialMask.credential(variable.getName().replace("@", ""));
        }

        /** IN 两侧按相同列序对应，标量、行值与子查询分别处理。行列不匹配时放弃展示原文。 */
        private static void maskIn(SQLExpr left, List<SQLExpr> targets, SQLSelect query) {
            var columns = rowItems(left);
            if (columns == null) {
                if (sensitive(left)) {
                    if (query == null) {
                        targets.replaceAll(MaskingVisitor::mask);
                    } else {
                        projection(query.getQuery(), 0);
                    }
                }
                return;
            }
            for (int i = 0; i < columns.size(); i++) {
                if (!sensitive(columns.get(i))) {
                    continue;
                }
                for (var target : targets) {
                    var fields = rowItems(target);
                    if (fields == null || fields.size() != columns.size()) {
                        throw new IllegalArgumentException("SQL row size");
                    }
                    fields.set(i, mask(fields.get(i)));
                }
                if (query != null) {
                    projection(query.getQuery(), i);
                }
            }
        }

        /** 接受括号行构造器和 MySQL 的显式 ROW 语法，不把普通函数参数当作多列。 */
        private static List<SQLExpr> rowItems(SQLExpr expr) {
            if (expr instanceof SQLListExpr row) {
                return row.getItems();
            }
            if (expr instanceof SQLMethodInvokeExpr call && "ROW".equalsIgnoreCase(call.getMethodName())) {
                return call.getArguments();
            }
            return null;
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
