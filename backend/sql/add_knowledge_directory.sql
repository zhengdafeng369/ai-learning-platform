CREATE TABLE IF NOT EXISTS t_knowledge_directory (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  subject VARCHAR(20) NOT NULL,
  parent_id BIGINT NOT NULL DEFAULT 0,
  name VARCHAR(100) NOT NULL,
  grade VARCHAR(20) DEFAULT NULL,
  sort_order INT NOT NULL DEFAULT 0,
  knowledge_id BIGINT DEFAULT NULL,
  UNIQUE KEY uk_directory_knowledge (knowledge_id),
  KEY idx_directory_subject (subject,id)
);
CREATE TABLE IF NOT EXISTS t_knowledge_directory_scope (
  subject VARCHAR(20) NOT NULL PRIMARY KEY
);
