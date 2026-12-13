CREATE TABLE IF NOT EXISTS t_independent_teacher_invite (
    teacher_id BIGINT PRIMARY KEY,
    invite_code CHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS t_independent_teacher_student (
    teacher_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    joined_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (teacher_id, student_id),
    KEY idx_independent_student (student_id)
) ENGINE=InnoDB;
