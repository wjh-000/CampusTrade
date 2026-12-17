-- 在测试库进入 campus_trade 后执行。EXPLAIN ANALYZE 会实际读取数据。
EXPLAIN SELECT * FROM item WHERE status='ACTIVE' AND category='BOOKS'
  AND stock>0 ORDER BY id DESC LIMIT 8;
EXPLAIN ANALYZE SELECT * FROM trade_order WHERE buyer_id=3 ORDER BY id DESC LIMIT 10;
EXPLAIN SELECT id FROM trade_order WHERE status='PENDING'
  AND expires_at<=1800000000000 ORDER BY expires_at LIMIT 100;
EXPLAIN ANALYZE SELECT id FROM item
  WHERE status='ACTIVE' AND stock>0 AND LOWER(title) LIKE '%test%' ORDER BY id DESC LIMIT 8;
-- 有 performance_schema 权限时，检查扫描行数和平均执行时间，按总耗时降序。
SELECT DIGEST_TEXT, COUNT_STAR, ROUND(AVG_TIMER_WAIT/1000000000,3) AS avg_ms,
       SUM_ROWS_EXAMINED, SUM_ROWS_SENT
FROM performance_schema.events_statements_summary_by_digest
WHERE SCHEMA_NAME='campus_trade'
ORDER BY SUM_TIMER_WAIT DESC LIMIT 10;
