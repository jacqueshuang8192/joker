package com.j.joker.game;

import com.mybatisflex.core.dialect.IDialect;
import com.mybatisflex.core.dialect.KeywordWrap;
import com.mybatisflex.core.dialect.LimitOffsetProcessor;
import com.mybatisflex.core.dialect.impl.CommonsDialectImpl;
import com.mybatisflex.core.query.CPI;
import com.mybatisflex.core.query.QueryColumn;
import com.mybatisflex.core.query.QueryCondition;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowCPI;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.scripting.defaults.DefaultParameterHandler;
import org.apache.ibatis.session.Configuration;

import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 在调用方已有的游戏事务上执行 Flex 查询。连接、提交和回滚均由账本持有。 */
public final class GameSql {
    private GameSql() {}

    private static final IDialect MYSQL =
            new CommonsDialectImpl(KeywordWrap.BACK_QUOTE, LimitOffsetProcessor.MYSQL);
    private static final Map<String, Configuration> MAPPERS = new ConcurrentHashMap<>();

    /** 表名、列名仅来自代码中的固定投影或已计算的游戏分表号。 */
    public static QueryColumn field(String name) {
        int dot = name.indexOf('.');
        return dot < 0
                ? new QueryColumn(name)
                : new QueryColumn(name.substring(0, dot), name.substring(dot + 1));
    }

    public static QueryWrapper select(String table, String... columns) {
        return QueryWrapper.create()
                .select(Arrays.stream(columns).map(GameSql::field).toList())
                .from(table);
    }

    public static PreparedStatement prepare(Connection db, QueryWrapper query) throws SQLException {
        return bind(db, MYSQL.forSelectByQuery(query), CPI.getValueArray(query));
    }

    public static int insert(Connection db, String table, Row values) throws SQLException {
        try (var statement =
                bind(db, MYSQL.forInsertRow(null, table, values), values.obtainInsertValues())) {
            return statement.executeUpdate();
        }
    }

    public static int update(Connection db, String table, Row values, QueryCondition where)
            throws SQLException {
        var query = filter(table, where);
        // 使用与 Flex RowMapper 一致的参数顺序：更新表达式在前，筛选条件在后。
        try (var statement =
                bind(
                        db,
                        MYSQL.forUpdateByQuery(query, values),
                        RowCPI.obtainModifyValues(values),
                        CPI.getValueArray(query))) {
            return statement.executeUpdate();
        }
    }

    public static int delete(Connection db, String table, QueryCondition where)
            throws SQLException {
        var query = filter(table, where);
        try (var statement = bind(db, MYSQL.forDeleteByQuery(query), CPI.getValueArray(query))) {
            return statement.executeUpdate();
        }
    }

    private static QueryWrapper filter(String table, QueryCondition where) {
        if (where == null || !where.checkEffective())
            throw new IllegalArgumentException("游戏账本变更必须指定记录");
        return QueryWrapper.create().from(table).where(where);
    }

    private static PreparedStatement bind(Connection db, String sql, Object[]... groups)
            throws SQLException {
        var statement = db.prepareStatement(sql);
        try {
            int i = 1;
            for (var group : groups) for (Object value : group) statement.setObject(i++, value);
            return statement;
        } catch (Throwable failure) {
            try {
                statement.close();
            } catch (Throwable closeErr) {
                failure.addSuppressed(closeErr);
            }
            throw failure;
        }
    }

    /** 复杂联表及 MySQL 专有写法保存在具名 XML，沿用 MyBatis 类型处理器和 foreach 绑定。 */
    public static PreparedStatement mapped(Connection db, String id, Map<String, ?> values)
            throws SQLException {
        int dot = id == null ? -1 : id.lastIndexOf('.');
        if (dot <= 0) throw new IllegalArgumentException("无效的游戏账本映射标识: " + id);
        String namespace = id.substring(0, dot);
        var mapper = MAPPERS.computeIfAbsent(namespace, GameSql::loadMapper).getMappedStatement(id);
        var bound = mapper.getBoundSql(values);
        var statement = db.prepareStatement(bound.getSql());
        try {
            new DefaultParameterHandler(mapper, values, bound).setParameters(statement);
            return statement;
        } catch (Throwable failure) {
            try {
                statement.close();
            } catch (Throwable closeErr) {
                failure.addSuppressed(closeErr);
            }
            throw failure;
        }
    }

    private static Configuration loadMapper(String namespace) {
        String file = "game-mapper/" + namespace.substring(namespace.lastIndexOf('.') + 1) + ".xml";
        try (var in = GameSql.class.getClassLoader().getResourceAsStream(file)) {
            if (in == null) throw new IllegalStateException("找不到游戏账本映射 " + file);
            var config = new Configuration();
            new XMLMapperBuilder(in, config, file, config.getSqlFragments()).parse();
            return config;
        } catch (IOException error) {
            throw new IllegalStateException("读取游戏账本映射失败 " + file, error);
        }
    }
}
