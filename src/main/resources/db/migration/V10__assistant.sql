CREATE TABLE IF NOT EXISTS photo_feature (
  photo_id VARCHAR(36) PRIMARY KEY,
  pixels VARBINARY(192) NOT NULL,
  FOREIGN KEY(photo_id) REFERENCES photo(id)
);

CREATE TABLE IF NOT EXISTS review_hint (
  item_id BIGINT PRIMARY KEY,
  reason VARCHAR(180) NOT NULL,
  updated_at BIGINT NOT NULL,
  FOREIGN KEY(item_id) REFERENCES item(id)
);

CREATE TABLE IF NOT EXISTS order_condition (
  order_id BIGINT PRIMARY KEY,
  category VARCHAR(16) NOT NULL,
  quality VARCHAR(16) NOT NULL,
  FOREIGN KEY(order_id) REFERENCES trade_order(id)
);
