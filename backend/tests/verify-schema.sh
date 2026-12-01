# 两套 Compose 冒烟测试共用。传入执行只读 SQL 的函数和仓库路径。
verify_schema() {
  local query=$1 root=$2 expected applied differences tables file
  local migrations=("$root"/backend/api/src/main/resources/db/migration/V*__*.sql)
  expected=$(for file in "${migrations[@]}"; do basename "$file"; done | LC_ALL=C sort)
  applied=$("$query" <<<"SELECT script FROM flyway_schema_history WHERE type='SQL' AND success=1 ORDER BY BINARY script")
  if ! diff -u <(printf '%s\n' "$expected") <(printf '%s\n' "$applied"); then
    echo 'Flyway 已执行的迁移与本次提交的 SQL 文件不一致。' >&2
    return 1
  fi

  differences=$({ echo 'SET @joker_exact_schema=1;'; cat "$root/tools/check-schema.sql"; } | "$query")
  if [[ -n $differences ]]; then
    printf '空库的表或字段与清单不一致：\n%s\n' "$differences" >&2
    return 1
  fi
  tables=$("$query" <<<"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name <> 'flyway_schema_history'")
  printf '已核对 %s 个 Flyway 迁移和业务表结构，当前数据库共有 %s 张业务表。\n' "${#migrations[@]}" "$tables"
}
