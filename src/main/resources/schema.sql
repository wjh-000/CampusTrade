-- 所有金额均为元，时间为 UTC epoch 毫秒。使用逻辑下架，保留历史订单。
CREATE TABLE IF NOT EXISTS account (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  username VARCHAR(32) NOT NULL UNIQUE,
  password_hash VARCHAR(100) NOT NULL,
  nickname VARCHAR(32) NOT NULL,
  campus VARCHAR(48) NOT NULL,
  role_name VARCHAR(12) NOT NULL,
  enabled BOOLEAN NOT NULL DEFAULT TRUE,
  token_version INT NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS photo (
  id VARCHAR(36) PRIMARY KEY,
  owner_id BIGINT NOT NULL,
  media_type VARCHAR(16) NOT NULL,
  content MEDIUMBLOB NOT NULL,
  FOREIGN KEY (owner_id) REFERENCES account(id)
);

CREATE TABLE IF NOT EXISTS item (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  seller_id BIGINT NOT NULL,
  title VARCHAR(64) NOT NULL,
  description VARCHAR(600) NOT NULL,
  category VARCHAR(16) NOT NULL,
  quality VARCHAR(16) NOT NULL,
  location VARCHAR(48) NOT NULL,
  cover VARCHAR(40) NOT NULL,
  price DECIMAL(10,2) NOT NULL CHECK (price > 0),
  stock INT NOT NULL CHECK (stock >= 0),
  sales INT NOT NULL DEFAULT 0,
  status VARCHAR(16) NOT NULL,
  version INT NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  FOREIGN KEY (seller_id) REFERENCES account(id),
  INDEX idx_item_new (status, id),
  INDEX idx_item_category (status, category, id),
  INDEX idx_item_price (status, price, id),
  INDEX idx_item_hot (status, sales, id),
  INDEX idx_item_owner (seller_id, id)
);

CREATE TABLE IF NOT EXISTS trade_order (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  buyer_id BIGINT NOT NULL,
  seller_id BIGINT NOT NULL,
  item_id BIGINT NOT NULL,
  request_id VARCHAR(64) NOT NULL,
  quantity INT NOT NULL CHECK (quantity > 0),
  title VARCHAR(64) NOT NULL,
  cover VARCHAR(40) NOT NULL,
  location VARCHAR(48) NOT NULL,
  unit_price DECIMAL(10,2) NOT NULL,
  total DECIMAL(12,2) NOT NULL,
  status VARCHAR(16) NOT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  expires_at BIGINT NOT NULL,
  FOREIGN KEY (buyer_id) REFERENCES account(id),
  FOREIGN KEY (seller_id) REFERENCES account(id),
  FOREIGN KEY (item_id) REFERENCES item(id),
  CONSTRAINT uk_buyer_request UNIQUE (buyer_id, request_id),
  INDEX idx_order_buyer (buyer_id, id),
  INDEX idx_order_seller (seller_id, id),
  INDEX idx_order_expiry (status, expires_at)
);

CREATE TABLE IF NOT EXISTS notice (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  order_id BIGINT,
  body VARCHAR(256) NOT NULL,
  seen BOOLEAN NOT NULL DEFAULT FALSE,
  created_at BIGINT NOT NULL,
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  INDEX idx_notice_recent (user_id, id),
  INDEX idx_notice_unread (user_id, seen)
);
