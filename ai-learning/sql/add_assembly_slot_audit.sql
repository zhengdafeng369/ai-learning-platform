ALTER TABLE t_ai_cost_operation ADD COLUMN assembly_slots JSON NULL;
ALTER TABLE t_similar_exercise ADD KEY idx_assembly_verified
    (tenant_id,verified,question_type,difficulty,primary_knowledge_id);
