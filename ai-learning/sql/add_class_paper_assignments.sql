CREATE TABLE IF NOT EXISTS t_class_paper_assignment (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  teacher_id BIGINT NOT NULL,
  title VARCHAR(120) NOT NULL,
  draft JSON NOT NULL,
  class_id BIGINT NULL,
  published_at DATETIME NULL,
  due_at DATETIME NULL,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_class_paper_teacher (tenant_id, teacher_id, updated_at)
);
CREATE TABLE IF NOT EXISTS t_class_paper_submission (
  assignment_id BIGINT NOT NULL,
  student_id BIGINT NOT NULL,
  student_name VARCHAR(255) NOT NULL,
  practice_id BIGINT NULL,
  submitted_at DATETIME NULL,
  PRIMARY KEY (assignment_id, student_id),
  KEY idx_class_paper_student (student_id, assignment_id),
  UNIQUE KEY uk_class_paper_practice (practice_id)
);

CREATE TABLE IF NOT EXISTS t_teacher_question_favorite (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  teacher_id BIGINT NOT NULL,
  category VARCHAR(60) NOT NULL,
  tags JSON NOT NULL,
  source_type VARCHAR(20) NOT NULL,
  source_label VARCHAR(255) NOT NULL,
  question JSON NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_teacher_favorite (tenant_id, teacher_id, id)
);
CREATE TABLE IF NOT EXISTS t_class_paper_notice_target (
  notice_id BIGINT NOT NULL PRIMARY KEY,
  student_id BIGINT NOT NULL
);
