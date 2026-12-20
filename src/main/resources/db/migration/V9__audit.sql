CREATE TABLE IF NOT EXISTS admin_action (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  actor BIGINT NOT NULL,
  operation VARCHAR(200) NOT NULL,
  created_at BIGINT NOT NULL,
  INDEX idx_admin_history(actor,id)
);
