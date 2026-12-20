CREATE INDEX idx_completed_amount ON trade_order(status,updated_at,total);
CREATE INDEX idx_refund_stats ON wallet_entry(kind,created_at,amount);
CREATE INDEX idx_timeline ON notice(order_id,id);
CREATE INDEX idx_market_seek ON item(status,category,id,stock);

CREATE TABLE IF NOT EXISTS stock_supply (
  item_id BIGINT PRIMARY KEY,
  supplied BIGINT NOT NULL,
  FOREIGN KEY(item_id) REFERENCES item(id)
);

-- 接管旧库时，以现存量加历史有效订单量建立起点。
INSERT INTO stock_supply(item_id,supplied)
SELECT i.id, i.stock+COALESCE(SUM(r.units),0)
FROM item i LEFT JOIN (
  SELECT COALESCE(l.item_id,o.item_id) AS item_id, o.quantity AS units
  FROM trade_order o LEFT JOIN bundle_purchase b ON b.order_id=o.id
  LEFT JOIN bundle_line l ON l.bundle_id=b.bundle_id
  WHERE o.status IN ('PENDING','ACCEPTED','COMPLETED')
) r ON r.item_id=i.id GROUP BY i.id,i.stock;

CREATE INDEX idx_item_reindex ON item(updated_at,id);
