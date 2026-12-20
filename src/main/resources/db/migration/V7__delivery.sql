CREATE TABLE IF NOT EXISTS trade_task (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  kind VARCHAR(16) NOT NULL,
  target_id BIGINT NOT NULL,
  due_at BIGINT NOT NULL,
  attempts INT NOT NULL DEFAULT 0,
  INDEX idx_dispatch(due_at,id)
);

CREATE TABLE IF NOT EXISTS avatar (
  user_id BIGINT PRIMARY KEY,
  media_type VARCHAR(32) NOT NULL,
  content MEDIUMBLOB NOT NULL,
  FOREIGN KEY(user_id) REFERENCES account(id)
);
