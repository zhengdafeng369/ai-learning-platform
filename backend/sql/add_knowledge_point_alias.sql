CREATE TABLE IF NOT EXISTS t_knowledge_point_alias (
    knowledge_id BIGINT NOT NULL,
    alias VARCHAR(100) NOT NULL,
    PRIMARY KEY (knowledge_id, alias),
    KEY idx_knowledge_point_alias_name (alias)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
