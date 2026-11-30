package com.j.joker.datasource;

import com.mybatisflex.core.query.CPI;
import com.mybatisflex.core.query.QueryColumn;
import com.mybatisflex.core.query.QueryCondition;
import com.mybatisflex.core.query.QueryMethods;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.row.Row;
import com.mybatisflex.core.row.RowMapper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.stereotype.Repository;

/** 通过受 Spring 管理的会话执行 Flex 查询，与钱包服务及审计写入共享事务。 */
@Repository
public class FlexStore {
    private final RowMapper mapper;

    public FlexStore(SqlSessionTemplate session) {
        mapper = session.getMapper(RowMapper.class);
    }

    // 表、列由调用方的固定投影提供；用户输入只作为 QueryCondition 的绑定值。
    public static QueryColumn field(String name) {
        int separator = name.indexOf('.');
        return separator < 0 ? new QueryColumn(name)
                : new QueryColumn(name.substring(0, separator), name.substring(separator + 1));
    }

    public static QueryWrapper select(String table, String... columns) {
        return QueryWrapper.create().select(Arrays.stream(columns).map(FlexStore::field).toList()).from(table);
    }

    /** 返回有类型读取方法的行；当整条投影均为 NULL 时仍保留这一行。 */
    public List<Row> rows(QueryWrapper query) {
        var rows = mapper.selectListByQuery(null, null, query);
        return rows.stream().map(row -> row == null ? new Row() : row).toList();
    }

    /** 对单例配置、已锁定账号等要求恰好一行的查询沿用原有行数校验。 */
    public Row one(QueryWrapper query) {
        return DataAccessUtils.requiredSingleResult(rows(query));
    }

    public List<Map<String, Object>> list(QueryWrapper query) {
        var columns = CPI.getSelectColumns(query);
        var result = new ArrayList<Map<String, Object>>();
        for (Row row : mapper.selectListByQuery(null, null, query)) {
            // 保持旧 HTTP 契约的列名、展示顺序和 SQL NULL，即使驱动没有向 Row 填入空值。
            var values = new LinkedHashMap<String,Object>();
            for (var column : columns) {
                String label = column.getAlias() == null ? column.getName() : column.getAlias();
                values.put(label, row == null ? null : row.getIgnoreCase(label));
            }
            result.add(values);
        }
        return result;
    }

    public long count(QueryWrapper query) {
        // RowMapper 对已有投影会直接读取首列。改用显式 COUNT(*)，保证返回匹配行数。
        QueryWrapper counted = query.clone();
        CPI.setSelectColumns(counted, List.of(QueryMethods.count()));
        return mapper.selectCountByQuery(null, null, counted);
    }

    public void insert(String table, Row row) {
        mapper.insert(null, table, row);
    }

    public int update(String table, Row row, QueryCondition condition) {
        return mapper.updateByQuery(null, table, row, writeFilter(condition));
    }

    public int delete(String table, QueryCondition condition) {
        return mapper.deleteByQuery(null, table, writeFilter(condition));
    }

    // Flex 会忽略未生效的筛选条件。写操作必须有实际条件，避免漏传主键时变更整张表。
    private static QueryWrapper writeFilter(QueryCondition condition) {
        if (condition == null || !condition.checkEffective()) {
            throw new IllegalArgumentException("数据变更必须指定记录");
        }
        return QueryWrapper.create().where(condition);
    }
}
