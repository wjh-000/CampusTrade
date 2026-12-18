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
  item_id BIGINT,
  body VARCHAR(256) NOT NULL,
  seen BOOLEAN NOT NULL DEFAULT FALSE,
  created_at BIGINT NOT NULL,
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  INDEX idx_notice_recent (user_id, id),
  INDEX idx_notice_unread (user_id, seen)
);

-- 收藏不占库存。以商品开头的索引服务于降价时的批量通知。
CREATE TABLE IF NOT EXISTS favorite (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  item_id BIGINT NOT NULL,
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (item_id) REFERENCES item(id),
  UNIQUE (user_id, item_id),
  INDEX idx_favorite_user (user_id, id),
  INDEX idx_favorite_item (item_id, user_id)
);

-- 每位买家对每件商品只有一个会话。未发送过消息的会话不打扰卖家。
CREATE TABLE IF NOT EXISTS chat_room (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  item_id BIGINT NOT NULL,
  buyer_id BIGINT NOT NULL,
  seller_id BIGINT NOT NULL,
  last_id BIGINT,
  context_order BIGINT DEFAULT 0 NOT NULL,
  FOREIGN KEY (item_id) REFERENCES item(id),
  FOREIGN KEY (buyer_id) REFERENCES account(id),
  FOREIGN KEY (seller_id) REFERENCES account(id),
  CONSTRAINT uk_room_context UNIQUE (item_id, buyer_id, context_order),
  INDEX idx_chat_buyer (buyer_id, last_id),
  INDEX idx_chat_seller (seller_id, last_id)
);

CREATE TABLE IF NOT EXISTS chat_message (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  room_id BIGINT NOT NULL,
  sender_id BIGINT NOT NULL,
  recipient_id BIGINT NOT NULL,
  request_id VARCHAR(64) NOT NULL,
  body VARCHAR(500) NOT NULL,
  created_at BIGINT NOT NULL,
  seen BOOLEAN NOT NULL DEFAULT FALSE,
  FOREIGN KEY (room_id) REFERENCES chat_room(id),
  FOREIGN KEY (sender_id) REFERENCES account(id),
  FOREIGN KEY (recipient_id) REFERENCES account(id),
  UNIQUE (room_id, sender_id, request_id),
  INDEX idx_message_history (room_id, id),
  INDEX idx_message_unread (recipient_id, seen, room_id, id)
);

-- 一单一份当前约定。每次提议和确认都增加版本，避免确认错方案。
CREATE TABLE IF NOT EXISTS meeting (
  order_id BIGINT PRIMARY KEY,
  proposed_by BIGINT NOT NULL,
  meet_at BIGINT NOT NULL,
  place VARCHAR(48) NOT NULL,
  confirmed BOOLEAN NOT NULL DEFAULT FALSE,
  version INT NOT NULL,
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  FOREIGN KEY (proposed_by) REFERENCES account(id)
);

-- 封面仍由 item.cover 保存，最多五张附图。旧商品无需迁移。
CREATE TABLE IF NOT EXISTS item_image (
  item_id BIGINT NOT NULL,
  position_no INT NOT NULL CHECK (position_no BETWEEN 1 AND 5),
  image_id VARCHAR(40) NOT NULL,
  PRIMARY KEY (item_id, position_no),
  UNIQUE (item_id, image_id),
  FOREIGN KEY (item_id) REFERENCES item(id)
);

-- 第二阶段只增加表，历史订单没有支付记录时仍按线下面交处理。
CREATE TABLE IF NOT EXISTS trade_review (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  order_id BIGINT NOT NULL,
  author_id BIGINT NOT NULL,
  target_id BIGINT NOT NULL,
  stars INT NOT NULL CHECK (stars BETWEEN 1 AND 5),
  body VARCHAR(300) NOT NULL,
  created_at BIGINT NOT NULL,
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  FOREIGN KEY (author_id) REFERENCES account(id),
  FOREIGN KEY (target_id) REFERENCES account(id),
  UNIQUE (order_id, author_id),
  INDEX idx_review_target (target_id, id)
);

CREATE TABLE IF NOT EXISTS wallet (
  user_id BIGINT PRIMARY KEY,
  balance DECIMAL(18,2) NOT NULL DEFAULT 0 CHECK (balance >= 0),
  FOREIGN KEY (user_id) REFERENCES account(id)
);

-- 流水只追加。正数代表入账，负数代表支出。
CREATE TABLE IF NOT EXISTS wallet_entry (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  order_id BIGINT,
  kind VARCHAR(16) NOT NULL,
  reference_key VARCHAR(80) NOT NULL,
  amount DECIMAL(18,2) NOT NULL,
  balance_after DECIMAL(18,2) NOT NULL,
  created_at BIGINT NOT NULL,
  FOREIGN KEY (user_id) REFERENCES wallet(user_id),
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  UNIQUE (user_id, kind, reference_key),
  INDEX idx_wallet_recent (user_id, id)
);

CREATE TABLE IF NOT EXISTS payment (
  order_id BIGINT PRIMARY KEY,
  state VARCHAR(16) NOT NULL,
  paid_at BIGINT NOT NULL,
  release_at BIGINT,
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  INDEX idx_payment_due (state, release_at)
);

CREATE TABLE IF NOT EXISTS service_case (
  order_id BIGINT PRIMARY KEY,
  reason VARCHAR(500) NOT NULL,
  has_proof BOOLEAN NOT NULL,
  state VARCHAR(16) NOT NULL,
  seller_reply VARCHAR(500),
  verdict VARCHAR(500),
  reviewer_id BIGINT,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  FOREIGN KEY (reviewer_id) REFERENCES account(id),
  INDEX idx_case_queue (state, updated_at)
);

-- 售后凭证与公开的商品图片分开存放，列表不读取二进制数据。
CREATE TABLE IF NOT EXISTS case_proof (
  order_id BIGINT PRIMARY KEY,
  media_type VARCHAR(16) NOT NULL,
  content MEDIUMBLOB NOT NULL,
  FOREIGN KEY (order_id) REFERENCES service_case(order_id)
);

CREATE TABLE IF NOT EXISTS item_report (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  item_id BIGINT NOT NULL,
  reporter_id BIGINT NOT NULL,
  item_version INT NOT NULL,
  title VARCHAR(64) NOT NULL,
  description VARCHAR(600) NOT NULL,
  cover VARCHAR(40) NOT NULL,
  reason VARCHAR(500) NOT NULL,
  state VARCHAR(16) NOT NULL,
  verdict VARCHAR(500),
  reviewer_id BIGINT,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  FOREIGN KEY (item_id) REFERENCES item(id),
  FOREIGN KEY (reporter_id) REFERENCES account(id),
  FOREIGN KEY (reviewer_id) REFERENCES account(id),
  UNIQUE (reporter_id, item_id, item_version),
  INDEX idx_report_queue (state, id),
  INDEX idx_report_user (reporter_id, id)
);

-- 一个用户对同一件商品只保留最近一次访问。删除足迹不影响收藏和交易。
CREATE TABLE IF NOT EXISTS item_visit (
  user_id BIGINT NOT NULL,
  item_id BIGINT NOT NULL,
  visited_at BIGINT NOT NULL,
  PRIMARY KEY (user_id, item_id),
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (item_id) REFERENCES item(id),
  INDEX idx_visit_recent (user_id, visited_at)
);

-- 活动规则发布后不可变。优惠券在领取时占名额，秒杀在下单时占名额。
CREATE TABLE IF NOT EXISTS promotion (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  item_id BIGINT NOT NULL,
  kind VARCHAR(10) NOT NULL CHECK (kind IN ('COUPON','FLASH')),
  discount DECIMAL(10,2) NOT NULL CHECK (discount > 0),
  min_spend DECIMAL(10,2) NOT NULL CHECK (min_spend >= 0),
  quota INT NOT NULL,
  remaining INT NOT NULL,
  CHECK (remaining >= 0 AND remaining <= quota),
  starts_at BIGINT NOT NULL,
  ends_at BIGINT NOT NULL,
  FOREIGN KEY (item_id) REFERENCES item(id),
  INDEX idx_promo_item (item_id, ends_at),
  INDEX idx_promo_end (ends_at)
);

CREATE TABLE IF NOT EXISTS promotion_holder (
  promotion_id BIGINT NOT NULL,
  buyer_id BIGINT NOT NULL,
  order_id BIGINT UNIQUE,
  PRIMARY KEY (promotion_id, buyer_id),
  FOREIGN KEY (promotion_id) REFERENCES promotion(id),
  FOREIGN KEY (buyer_id) REFERENCES account(id),
  FOREIGN KEY (order_id) REFERENCES trade_order(id)
);

-- 即使取消后归还资格，重试也需要知道原请求选了哪个活动。
CREATE TABLE IF NOT EXISTS order_promotion (
  order_id BIGINT PRIMARY KEY,
  promotion_id BIGINT NOT NULL,
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  FOREIGN KEY (promotion_id) REFERENCES promotion(id)
);

-- 学籍与用户自行填写的校区分开。线下核验，不存证件号、照片或联系方式。
CREATE TABLE IF NOT EXISTS enrollment (
  user_id BIGINT PRIMARY KEY,
  school VARCHAR(48) NOT NULL,
  state VARCHAR(12) NOT NULL,
  reviewer_id BIGINT,
  version INT NOT NULL DEFAULT 0,
  updated_at BIGINT NOT NULL,
  FOREIGN KEY (user_id) REFERENCES account(id),
  FOREIGN KEY (reviewer_id) REFERENCES account(id),
  INDEX idx_school (state,school,user_id)
);

CREATE TABLE IF NOT EXISTS seller_follow (
  follower_id BIGINT NOT NULL,
  seller_id BIGINT NOT NULL,
  created_at BIGINT NOT NULL,
  PRIMARY KEY (follower_id,seller_id),
  FOREIGN KEY (follower_id) REFERENCES account(id),
  FOREIGN KEY (seller_id) REFERENCES account(id),
  INDEX idx_follow_seller (seller_id,follower_id)
);

CREATE TABLE IF NOT EXISTS wanted (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  buyer_id BIGINT NOT NULL,
  keyword VARCHAR(40) NOT NULL,
  category VARCHAR(16) NOT NULL,
  budget DECIMAL(10,2) NOT NULL CHECK (budget>0),
  active BOOLEAN NOT NULL DEFAULT TRUE,
  created_at BIGINT NOT NULL,
  FOREIGN KEY (buyer_id) REFERENCES account(id),
  INDEX idx_wanted_recent (active,id),
  INDEX idx_wanted_match (active,category,budget),
  INDEX idx_wanted_owner (buyer_id,id)
);

-- 清仓包在发布时记录各单品快照，买家下单时才占用每样一件的库存。
CREATE TABLE IF NOT EXISTS graduation_bundle (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  seller_id BIGINT NOT NULL,
  title VARCHAR(48) NOT NULL,
  location VARCHAR(48) NOT NULL,
  total DECIMAL(10,2) NOT NULL CHECK (total>0),
  state VARCHAR(12) NOT NULL,
  ends_at BIGINT NOT NULL,
  FOREIGN KEY (seller_id) REFERENCES account(id),
  INDEX idx_bundle_open (state,id),
  INDEX idx_bundle_owner (seller_id,id)
);

CREATE TABLE IF NOT EXISTS bundle_line (
  bundle_id BIGINT NOT NULL,
  item_id BIGINT NOT NULL,
  title VARCHAR(64) NOT NULL,
  price DECIMAL(10,2) NOT NULL,
  cover VARCHAR(40) NOT NULL,
  PRIMARY KEY (bundle_id,item_id),
  FOREIGN KEY (bundle_id) REFERENCES graduation_bundle(id),
  FOREIGN KEY (item_id) REFERENCES item(id)
);

CREATE TABLE IF NOT EXISTS bundle_purchase (
  order_id BIGINT PRIMARY KEY,
  bundle_id BIGINT NOT NULL,
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  FOREIGN KEY (bundle_id) REFERENCES graduation_bundle(id)
);

-- 每次面交的时限及核验只属于一张订单。验证码不以明文落库。
CREATE TABLE IF NOT EXISTS handover (
  order_id BIGINT PRIMARY KEY,
  deadline BIGINT NOT NULL,
  reminded BOOLEAN DEFAULT FALSE NOT NULL,
  applicant BIGINT,
  revision INT DEFAULT 0 NOT NULL,
  code_hash VARCHAR(64),
  validity BIGINT,
  attempts INT DEFAULT 0 NOT NULL,
  verified BOOLEAN DEFAULT FALSE NOT NULL,
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  INDEX idx_deadline (reminded, deadline)
);

CREATE TABLE IF NOT EXISTS trade_bid (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  item_id BIGINT NOT NULL,
  buyer_id BIGINT NOT NULL,
  amount DECIMAL(10,2) NOT NULL,
  list_price DECIMAL(10,2) NOT NULL,
  state VARCHAR(16) NOT NULL,
  revision INT NOT NULL,
  expires BIGINT NOT NULL,
  order_id BIGINT UNIQUE,
  FOREIGN KEY (item_id) REFERENCES item(id),
  FOREIGN KEY (buyer_id) REFERENCES account(id),
  FOREIGN KEY (order_id) REFERENCES trade_order(id),
  INDEX idx_bid_buyer (buyer_id,id),
  INDEX idx_bid_item (item_id,buyer_id,state)
);

CREATE TABLE IF NOT EXISTS wait_entry (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  item_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  FOREIGN KEY (item_id) REFERENCES item(id),
  FOREIGN KEY (user_id) REFERENCES account(id),
  UNIQUE (item_id,user_id),
  INDEX idx_queue (item_id,id)
);
