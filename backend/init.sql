
drop table if exists t_role;
drop table if exists t_user_role;
drop table if exists t_org;
CREATE TABLE `t_tenant` (
                            `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '租户ID',
                            `tenant_name` VARCHAR(100) NOT NULL COMMENT '租户名称',
                            `tenant_code` VARCHAR(50) NOT NULL UNIQUE COMMENT '租户编码',
                            `contact_name` VARCHAR(50) COMMENT '联系人',
                            `contact_phone` VARCHAR(20) COMMENT '联系电话',
                            `contact_email` VARCHAR(100) COMMENT '联系邮箱',
                            `address` VARCHAR(255) COMMENT '地址',
                            `status` TINYINT DEFAULT 1 COMMENT '状态（0禁用 1正常）',
                            `expire_time` DATETIME COMMENT '租约到期时间',
                            `remark` VARCHAR(500) COMMENT '备注',
                            `deleted` TINYINT(1) DEFAULT 0 COMMENT '逻辑删除',
                            `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
                            `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                            `create_by` BIGINT,
                            `update_by` BIGINT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='租户表';


drop table if exists t_user;
CREATE TABLE t_user
(
    id                BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '用户ID',
    user_no           VARCHAR(32) UNIQUE COMMENT '用户编号',
    username          VARCHAR(255) NOT NULL UNIQUE COMMENT '用户名',
    password          VARCHAR(255) NOT NULL COMMENT '密码',
    phone             VARCHAR(20) UNIQUE COMMENT '手机号',
    email             VARCHAR(100) COMMENT '邮箱',
    id_card           VARCHAR(255) COMMENT '身份证号加密值',
    address           VARCHAR(255) COMMENT '家庭住址',
    grade             VARCHAR(32) COMMENT '年级',
    gender            TINYINT DEFAULT 0 COMMENT '性别 0未知 1男 2女',
    birthday          DATE COMMENT '生日',
    status            TINYINT DEFAULT 1 COMMENT '状态 0禁用 1正常',
    user_type         TINYINT COMMENT '用户类型:1学生 2家长 3老师 4机构管理员 5超级管理员 6销售',
    org_code            BIGINT COMMENT '所属机构ID',
    last_login_time   DATETIME COMMENT '最后登录时间',
    last_login_ip     VARCHAR(64) COMMENT '最后登录IP',
    login_count       INT DEFAULT 0 COMMENT '登录次数',
    remark            VARCHAR(500) COMMENT '备注',
    deleted           TINYINT(1) DEFAULT 0 COMMENT '逻辑删除',
    create_by         BIGINT COMMENT '创建人',
    create_time       DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_by         BIGINT COMMENT '更新人',
    update_time       DATETIME DEFAULT CURRENT_TIMESTAMP
    ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_phone (phone),
    INDEX idx_org_id (org_code),
    INDEX idx_user_type (user_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户基础表';

CREATE TABLE t_role
(
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    role_code   VARCHAR(50) UNIQUE COMMENT '角色编码',
    role_name   VARCHAR(50) COMMENT '角色名称',
    remark      VARCHAR(255),
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE t_user_role
(
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_code   VARCHAR(32) NOT NULL,
    role_code   VARCHAR(50) NOT NULL,
    remark      VARCHAR(255),
    create_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_user_role (user_code, role_code)
);



-- ================================
-- 机构表
-- ================================
CREATE TABLE t_org
(
    id                BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '机构ID',
    org_name          VARCHAR(200)       NOT NULL COMMENT '机构名称',
    org_code          VARCHAR(64) UNIQUE NOT NULL COMMENT '机构唯一编码',
    short_name        VARCHAR(100) COMMENT '机构简称',
    org_type          TINYINT  DEFAULT 1 COMMENT '机构类型:1、教培机构 2、学校 3、工作室 4、个人教师',
    logo              VARCHAR(500) COMMENT '机构Logo',
    contact_name      VARCHAR(64) COMMENT '机构联系人',
    contact_phone     VARCHAR(20) COMMENT '机构联系电话',
    contact_email     VARCHAR(100) COMMENT '机构联系邮箱',
    province          VARCHAR(50) COMMENT '省份',
    city              VARCHAR(50) COMMENT '城市',
    district          VARCHAR(50) COMMENT '区县',
    address           VARCHAR(255) COMMENT '详细地址',
    longitude         DECIMAL(10, 6) COMMENT '经度',
    latitude          DECIMAL(10, 6) COMMENT '纬度',
    license_no        VARCHAR(100) COMMENT '营业执照编号',
    legal_person      VARCHAR(64) COMMENT '法人姓名',
    expire_time       DATETIME COMMENT '机构服务到期时间',
    max_teacher_count INT      DEFAULT 0 COMMENT '最大教师数量限制',
    max_student_count INT      DEFAULT 0 COMMENT '最大学生数量限制',
    storage_size      BIGINT   DEFAULT 0 COMMENT '存储空间大小限制(MB)',
    used_storage_size BIGINT   DEFAULT 0 COMMENT '已使用存储空间(MB)',
    version_type      TINYINT  DEFAULT 1 COMMENT '套餐版本：1、 基础版 2、 专业版 3、 企业版',
    status            TINYINT  DEFAULT 1 COMMENT '状态：0、 禁用 1、 正常 2、 已过期',
    deleted         tinyint(1) DEFAULT 0  COMMENT '逻辑删除标记 0、未删除 1、已删除',
    remark            VARCHAR(500) COMMENT '备注信息',
    create_by         BIGINT COMMENT '创建人ID',
    create_time       DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by         BIGINT COMMENT '更新人ID',
    update_time       DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX idx_org_code (org_code),
    INDEX idx_contact_phone (contact_phone),
    INDEX idx_status (status)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='机构信息表';



-- ================================
-- 学生家长关系表
-- ================================
CREATE TABLE t_student_parent
(
    id                BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键ID',
    student_id        BIGINT  NOT NULL COMMENT '学生用户ID',
    parent_id         BIGINT  NOT NULL COMMENT '家长用户ID',
    relation_type     TINYINT NOT NULL COMMENT '与学生关系：1、父亲 2、母亲 3、爷爷 4、奶奶 5、外公 6、外婆 7、其他监护人',
    is_primary        TINYINT  DEFAULT 0 COMMENT ' 是否主联系人： 0、否 1、是  ',
    emergency_contact TINYINT  DEFAULT 0 COMMENT ' 是否紧急联系人： 0、否 1、是  ',
    bind_status       TINYINT  DEFAULT 1 COMMENT '绑定状态： 0、已解绑 1、正常',
    bind_time         DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '绑定时间',
    unbind_time       DATETIME COMMENT '解绑时间',
    remark            VARCHAR(255) COMMENT '备注信息',
    create_by         BIGINT COMMENT '创建人ID',
    create_time       DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by         BIGINT COMMENT '更新人ID',
    update_time       DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_student_parent (student_id, parent_id),
    INDEX idx_student_id (student_id),
    INDEX idx_parent_id (parent_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='学生与家长关系表';



-- ================================
-- 老师学生关系表
-- ================================
CREATE TABLE t_teacher_student
(
    id             BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键ID',
    teacher_code   BIGINT NOT NULL COMMENT '老师用户ID',
    student_code   BIGINT NOT NULL COMMENT '学生用户ID',
    org_code       BIGINT COMMENT '所属机构ID',
    class_code     BIGINT COMMENT '所属班级ID',
    subject_code   VARCHAR(50) COMMENT '教学科目编码：CHINESE = 语文、 MATH = 数学、ENGLISH = 英语、PHYSICS = 物理、CHEMISTRY = 化学',
    relation_type  TINYINT  DEFAULT 1 COMMENT '关系类型： 1、主讲老师 2、辅导老师 3、班主任 4、助教 5、代课老师',
    start_time     DATETIME COMMENT '开始教学时间',
    end_time       DATETIME COMMENT '结束教学时间',
    bind_status    TINYINT  DEFAULT 1 COMMENT ' 状态： 0、已结束 1、正常 ',
    lesson_count   INT      DEFAULT 0 COMMENT '累计授课次数',
    total_duration INT      DEFAULT 0 COMMENT '累计授课时长(分钟)',
    remark         VARCHAR(255) COMMENT '备注信息',
    create_by      BIGINT COMMENT '创建人ID',
    create_time    DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by      BIGINT COMMENT '更新人ID',
    update_time    DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_teacher_student_subject (teacher_code, student_code, subject_code),
    INDEX idx_teacher_id (teacher_code),
    INDEX idx_student_id (student_code),
    INDEX idx_org_id (org_code),
    INDEX idx_class_id (class_code)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='老师与学生关系表';



-- ================================
-- 班级表
-- ================================
CREATE TABLE t_class
(
    id                     BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '班级ID',
    class_name             VARCHAR(100) NOT NULL COMMENT '班级名称',
    class_code             VARCHAR(50) UNIQUE COMMENT '班级编码',
    org_code               BIGINT       NOT NULL COMMENT '所属机构ID',
    grade_code             VARCHAR(50) COMMENT '年级编码：G1、一年级  G2、 二年级 ... C1、初一 C2、初二 H1、高一',
    class_type             TINYINT  DEFAULT 1 COMMENT '班级类型：1、 普通班 2、VIP班 3、一对一 4、 直播班  5、 AI训练班',
    head_teacher_code      BIGINT COMMENT '班主任用户ID',
    assistant_teacher_code BIGINT COMMENT '助教老师ID',
    max_student_count      INT      DEFAULT 0 COMMENT '最大学生人数',
    current_student_count  INT      DEFAULT 0 COMMENT '当前学生人数',
    start_date             DATE COMMENT '开班日期',
    end_date               DATE COMMENT '结课日期',
    class_schedule         VARCHAR(500) COMMENT '课程时间安排',
    classroom              VARCHAR(100) COMMENT '教室名称',
    cover_image            VARCHAR(500) COMMENT '班级封面图',
    description            TEXT COMMENT '班级介绍',
    status                 TINYINT  DEFAULT 1 COMMENT '班级状态： 0、已停用 1、正常 2、已结课',
    deleted         tinyint(1) DEFAULT 0  COMMENT '逻辑删除标记 0、未删除 1、已删除',
    remark                 VARCHAR(500) COMMENT '备注信息',
    create_by              BIGINT COMMENT '创建人ID',
    create_time            DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by              BIGINT COMMENT '更新人code',
    update_time            DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',

    INDEX idx_org_id (org_code),
    INDEX idx_head_teacher_id (head_teacher_code),
    INDEX idx_grade_code (grade_code)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='班级信息表';



-- ================================
-- 老师班级关系表
-- ================================
CREATE TABLE t_teacher_class
(
    id           BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键ID',
    teacher_code BIGINT NOT NULL COMMENT '老师用户ID',
    class_code   BIGINT NOT NULL COMMENT '班级ID',
    org_code     BIGINT COMMENT '所属机构ID',
    subject_code VARCHAR(50) COMMENT '授课科目：CHINESE 语文, MATH 数学, ENGLISH 英语, PHYSICS 物理, CHEMISTRY 化学',
    teacher_role TINYINT       DEFAULT 1 COMMENT '教师角色： 1、主讲老师, 2、班主任 ,3、助教,4、代课老师',
    weekly_hours DECIMAL(5, 2) DEFAULT 0 COMMENT '每周课时数',
    join_time    DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '加入班级时间',
    leave_time   DATETIME COMMENT '离开班级时间',
    status       TINYINT       DEFAULT 1 COMMENT '状态：0 已退出 1 正常',
    remark       VARCHAR(255) COMMENT '备注信息',
    create_by    BIGINT COMMENT '创建人code',
    create_time  DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by    BIGINT COMMENT '更新人code',
    update_time  DATETIME      DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY uk_teacher_class_subject (teacher_code, class_code, subject_code),
    INDEX idx_teacher_id (teacher_code),
    INDEX idx_class_id (class_code),
    INDEX idx_org_id (org_code)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='老师与班级关系表';


CREATE TABLE t_course
(
    id                    BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '课程ID',
    course_name           VARCHAR(200) NOT NULL COMMENT '课程名称',
    course_code           VARCHAR(64) UNIQUE COMMENT '课程编码',
    org_id                BIGINT       NOT NULL COMMENT '所属机构ID',
    subject_code          VARCHAR(50) COMMENT '科目编码：CHINESE、语文，MATH、数学，ENGLISH、英语，PHYSICS、物理，CHEMISTRY、化学',
    grade_code            VARCHAR(50) COMMENT '适用年级',
    course_type           TINYINT        DEFAULT 1 COMMENT '课程类型：1、小班课，2、一对一，3、直播课，4、录播课，5、AI课程',
    teacher_id            BIGINT COMMENT '主讲老师ID',
    assistant_teacher_id  BIGINT COMMENT '助教老师ID',
    total_hours           DECIMAL(6, 2)  DEFAULT 0 COMMENT '总课时',
    lesson_count          INT            DEFAULT 0 COMMENT '总课次数',
    price                 DECIMAL(10, 2) DEFAULT 0 COMMENT '课程价格',
    max_student_count     INT            DEFAULT 0 COMMENT '最大学生数',
    current_student_count INT            DEFAULT 0 COMMENT '当前学生数',
    start_date            DATE COMMENT '开课日期',
    end_date              DATE COMMENT '结课日期',
    cover_image           VARCHAR(500) COMMENT '课程封面',
    description           TEXT COMMENT '课程介绍',
    status                TINYINT        DEFAULT 1 COMMENT '状态：0、已停用，1、招生中，2、进行中，3、已结课',
    deleted         tinyint(1) DEFAULT 0  COMMENT '逻辑删除标记 0、未删除 1、已删除',
    create_by             BIGINT COMMENT '创建人',
    create_time           DATETIME       DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by             BIGINT COMMENT '更新人',
    update_time           DATETIME       DEFAULT CURRENT_TIMESTAMP
        ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='课程信息表';
# 课程排课表
CREATE TABLE t_course_schedule
(
    id                   BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '排课ID',
    course_id            BIGINT   NOT NULL COMMENT '课程ID',
    org_id               BIGINT   NOT NULL COMMENT '机构ID',
    class_id             BIGINT COMMENT '班级ID',
    teacher_id           BIGINT   NOT NULL COMMENT '授课老师ID',
    assistant_teacher_id BIGINT COMMENT '助教老师ID',
    lesson_no            INT COMMENT '第几课时',
    lesson_title         VARCHAR(200) COMMENT '课时标题',
    subject_code         VARCHAR(50) COMMENT '科目编码',
    classroom            VARCHAR(100) COMMENT '教室',
    teaching_mode        TINYINT  DEFAULT 1 COMMENT '上课模式：1、 线下，2、线上直播，3、AI课程，4、双师课堂',
    start_time           DATETIME NOT NULL COMMENT '上课开始时间',
    end_time             DATETIME NOT NULL COMMENT '上课结束时间',
    duration             INT      DEFAULT 0 COMMENT '课程时长(分钟)',
    course_content       TEXT COMMENT '教学内容',
    homework_content     TEXT COMMENT '课后作业',
    teaching_goal        TEXT COMMENT '教学目标',
    schedule_status      TINYINT  DEFAULT 1 COMMENT '状态：0、 已取消，1、待上课，2、上课中，3、已结束',
    check_conflict       TINYINT  DEFAULT 1 COMMENT '是否检测时间冲突',
    deleted         tinyint(1) DEFAULT 0  COMMENT '逻辑删除标记 0、未删除 1、已删除',
    create_by            BIGINT COMMENT '创建人',
    create_time          DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_by            BIGINT COMMENT '更新人',
    update_time          DATETIME DEFAULT CURRENT_TIMESTAMP
    ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    INDEX idx_course_id (course_id),
    INDEX idx_teacher_id (teacher_id),
    INDEX idx_start_time (start_time)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='课程排课表';

CREATE TABLE t_course_student
(
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '主键ID',
    course_id          BIGINT NOT NULL COMMENT '课程ID',
    student_id         BIGINT NOT NULL COMMENT '学生ID',
    org_id             BIGINT COMMENT '机构ID',
    enroll_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '报名时间',
    source_type        TINYINT       DEFAULT 1 COMMENT '来源：1、正常报名，2、机构分配，3、AI推荐',
    pay_status         TINYINT       DEFAULT 0 COMMENT '缴费状态：0、未缴费，1、已缴费，2、已退款',
    learning_status    TINYINT       DEFAULT 1 COMMENT '学习状态：1、学习中，2、已结课，3、已退课',
    progress           DECIMAL(5, 2) DEFAULT 0 COMMENT '学习进度(%)',
    total_attend_count INT           DEFAULT 0 COMMENT '累计出勤次数',
    absent_count       INT           DEFAULT 0 COMMENT '缺勤次数',
    leave_count        INT           DEFAULT 0 COMMENT '请假次数',
    create_time        DATETIME      DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY uk_course_student (course_id, student_id),
    INDEX idx_student_id (student_id),
    INDEX idx_course_id (course_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='课程学生关联表';

CREATE TABLE t_class_record
(
    id                 BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '上课记录ID',
    schedule_id        BIGINT NOT NULL COMMENT '排课ID',
    course_id          BIGINT NOT NULL COMMENT '课程ID',
    teacher_id         BIGINT NOT NULL COMMENT '授课老师ID',
    org_id             BIGINT COMMENT '机构ID',
    actual_start_time  DATETIME COMMENT '实际上课时间',
    actual_end_time    DATETIME COMMENT '实际下课时间',
    actual_duration    INT      DEFAULT 0 COMMENT '实际课时(分钟)',
    teaching_summary   TEXT COMMENT '课堂总结',
    teaching_progress  TEXT COMMENT '教学进度',
    key_points         TEXT COMMENT '课堂重点',
    difficult_points   TEXT COMMENT '课堂难点',
    classroom_feedback TEXT COMMENT '课堂反馈',
    homework_assigned  TEXT COMMENT '布置作业',
    teacher_remark     TEXT COMMENT '教师备注',
    ai_analysis_status TINYINT  DEFAULT 0 COMMENT 'AI分析状态：0、未分析，1、已分析 ',
    recording_url      VARCHAR(500) COMMENT '课堂录播地址',
    attachment_url     VARCHAR(500) COMMENT '课件附件',
    create_time        DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    INDEX idx_schedule_id (schedule_id),
    INDEX idx_teacher_id (teacher_id)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='上课记录表';

CREATE TABLE t_attendance_record
(
    id                BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '考勤ID',
    schedule_id       BIGINT NOT NULL COMMENT '排课ID',
    course_id         BIGINT NOT NULL COMMENT '课程ID',
    student_id        BIGINT NOT NULL COMMENT '学生ID',
    attendance_status TINYINT  DEFAULT 1 COMMENT '出勤状态：1、正常，2、迟到，3、缺勤，4、请假，5、早退',
    sign_in_time      DATETIME COMMENT '签到时间',
    sign_out_time     DATETIME COMMENT '签退时间',
    leave_reason      VARCHAR(500) COMMENT '请假原因',
    teacher_remark    VARCHAR(500) COMMENT '教师备注',
    create_time       DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY uk_schedule_student (schedule_id, student_id),
    INDEX idx_student_id (student_id),
    INDEX idx_schedule_id (schedule_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='课程考勤记录表';



# ============================================================================================

drop table t_exam_activity;

drop table t_question;


CREATE TABLE `t_exam_activity` (
                                 `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '活动ID，主键',
                                 `title` VARCHAR(200) NOT NULL COMMENT '活动标题，如“2026年春季期中考试-数学”',
                                 `subject` VARCHAR(50) NOT NULL COMMENT '科目，如“数学”',
                                 `teacher_id` BIGINT NOT NULL COMMENT '创建教师ID，关联用户表',
                                 `paper_path` VARCHAR(500) COMMENT '标准试卷图片/PDF存储路径，如“/uploads/exam/101/paper/paper.pdf”',
                                 `total_score` DECIMAL(5,2) DEFAULT 0 COMMENT '试卷总分，自动由所有题目分值累加得到，示例：100.00',
                                 `start_time` DATETIME COMMENT '考试开始时间，示例：2026-06-01 08:00:00',
                                 `end_time` DATETIME COMMENT '考试结束时间，示例：2026-06-01 10:00:00',
                                 `status` TINYINT DEFAULT 0 COMMENT '状态：0-未开始，1-进行中，2-批改中，3-已完成',
                                 `deleted` TINYINT(1) DEFAULT 0 COMMENT '逻辑删除：0-未删除，1-已删除',
                                 `tenant_id` BIGINT COMMENT '租户ID，多租户隔离',
                                 `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                                 `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                                 INDEX `idx_teacher` (`teacher_id`),
                                 INDEX `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考试活动表，代表一次考试或一套试卷的元数据';

drop table if exists t_knowledge_point;

CREATE TABLE `t_knowledge_point` (
                                     `id` bigint NOT NULL AUTO_INCREMENT COMMENT '知识点ID',
                                     `name` varchar(100) NOT NULL COMMENT '知识点名称',
                                     `code` varchar(50) DEFAULT NULL COMMENT '知识点编码（便于导入）',
                                     `parent_id` bigint DEFAULT '0' COMMENT '父知识点ID，0表示根节点',
                                     `subject` varchar(20) DEFAULT NULL COMMENT '学科（如Math, Chinese）',
                                     `level` tinyint DEFAULT '1' COMMENT '层级：1学科，2章，3节，4知识点',
                                     `sort_order` int DEFAULT '0' COMMENT '排序号',
                                     `description` text COMMENT '详细描述',
                                     `status` tinyint DEFAULT '1' COMMENT '状态：0禁用，1启用',
                                     `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
                                     `update_time` datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
                                     `deleted` tinyint(1) DEFAULT '0',
                                     `tenant_id` bigint DEFAULT NULL COMMENT '租户ID',
                                     PRIMARY KEY (`id`),
                                     KEY `idx_parent` (`parent_id`),
                                     KEY `idx_subject` (`subject`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识点表';



CREATE TABLE `t_student_upload` (
                                  `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '上传记录ID',
                                  `exam_activity_id` BIGINT NOT NULL COMMENT '考试活动ID',
                                  `student_id` BIGINT NOT NULL COMMENT '学生ID，关联用户表',
                                  `answer_file_paths` TEXT COMMENT '答题卡图片路径，多个用分号分隔，如“/path/1.png;/path/2.png”',
                                  `upload_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '上传时间',
                                  `status` TINYINT DEFAULT 0 COMMENT '批改状态：0-待批改，1-批改中，2-已批改',
                                  `error_log` TEXT COMMENT 'OCR或批改错误日志',
                                  UNIQUE KEY `uk_exam_student` (`exam_activity_id`, `student_id`),
                                  INDEX `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生答题卡上传记录';



CREATE TABLE `t_student_answer` (
                                  `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '明细ID',
                                  `exam_activity_id` BIGINT NOT NULL COMMENT '考试活动ID',
                                  `student_id` BIGINT NOT NULL COMMENT '学生ID',
                                  `question_id` BIGINT NOT NULL COMMENT '题目ID',
                                  `student_answer` VARCHAR(1000) COMMENT '学生答案（OCR识别文本）',
                                  `is_correct` TINYINT(1) DEFAULT 0 COMMENT '是否正确：0-错误，1-正确',
                                  `obtain_score` DECIMAL(5,2) DEFAULT 0 COMMENT '本题得分',
                                  `error_reason` VARCHAR(200) COMMENT '错误原因（人工/自动标记），如“知识点未掌握”、“计算失误”',
                                  `error_type` TINYINT COMMENT '错误类型：1-知识点错误，2-粗心，3-审题不清，4-时间不足，5-其他',
                                  `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
                                  INDEX `idx_exam_student` (`exam_activity_id`, `student_id`),
                                  INDEX `idx_question` (`question_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生每道题的答题明细，记录对错、得分和错误原因';


CREATE TABLE `t_exam_result` (
                               `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '汇总ID',
                               `exam_activity_id` BIGINT NOT NULL COMMENT '考试活动ID',
                               `student_id` BIGINT NOT NULL COMMENT '学生ID',
                               `total_score` DECIMAL(5,2) DEFAULT 0 COMMENT '总分',
                               `correct_rate` DECIMAL(5,2) DEFAULT 0 COMMENT '正确率（百分比），如 85.50',
                               `ranking` INT COMMENT '班级排名',
                               `submit_time` DATETIME COMMENT '提交批改完成时间',
                               UNIQUE KEY `uk_exam_student` (`exam_activity_id`, `student_id`),
                               INDEX `idx_ranking` (`exam_activity_id`, `ranking`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考试成绩汇总，便于快速查询和排名';


CREATE TABLE `t_knowledge_mastery` (
                                     `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '记录ID',
                                     `student_id` BIGINT NOT NULL COMMENT '学生ID',
                                     `knowledge_point_id` BIGINT NOT NULL COMMENT '知识点ID',
                                     `mastery_level` DECIMAL(5,2) DEFAULT 0 COMMENT '掌握度（0-100），如 75.50',
                                     `total_questions` INT DEFAULT 0 COMMENT '累计涉及该知识点的题目数',
                                     `correct_count` INT DEFAULT 0 COMMENT '累计正确次数',
                                     `last_exam_time` DATETIME COMMENT '最后一次涉及该知识点的考试时间',
                                     `trend` TINYINT COMMENT '掌握度变化趋势：-1-下降，0-平稳，1-上升',
                                     `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近更新时间',
                                     UNIQUE KEY `uk_student_kp` (`student_id`, `knowledge_point_id`),
                                     INDEX `idx_student` (`student_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生知识点掌握度，用于动态跟踪学习效果';

CREATE TABLE `t_exercise_paper` (
                                  `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '练习卷ID',
                                  `student_id` BIGINT NOT NULL COMMENT '学生ID（个人专属）或班级ID（班级共用）',
                                  `type` TINYINT NOT NULL COMMENT '类型：1-日常练习，2-专项突破，3-模拟测试',
                                  `title` VARCHAR(200) COMMENT '练习标题，如“二次函数专项练习”',
                                  `based_on` VARCHAR(100) COMMENT '基于的数据来源，如“错误知识点：二次函数；难度中等”',
                                  `questions` TEXT COMMENT '题目ID列表，JSON格式：[1,2,3]',
                                  `total_score` DECIMAL(5,2) COMMENT '总分',
                                  `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
                                  `status` TINYINT DEFAULT 1 COMMENT '状态：1-待完成，2-已完成',
                                  `completed_time` DATETIME COMMENT '完成时间',
                                  `score` DECIMAL(5,2) COMMENT '实际得分',
                                  INDEX `idx_student` (`student_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统生成的练习题或测试卷，可针对学生薄弱点自动出题';



CREATE TABLE `t_learning_feedback` (
                                     `id` BIGINT PRIMARY KEY AUTO_INCREMENT,
                                     `student_id` BIGINT NOT NULL,
                                     `feedback_type` TINYINT COMMENT '反馈类型：1-知识点薄弱提醒，2-错题练习推荐',
                                     `content` VARCHAR(500) COMMENT '反馈内容，如“您在二次函数上掌握度较低，建议练习相关题目”',
                                     `generated_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
                                     `read_status` TINYINT DEFAULT 0 COMMENT '是否已读',
                                     INDEX `idx_student` (`student_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习反馈建议';


CREATE TABLE `t_question` (
                              `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '题目ID',
                              `exam_activity_id` BIGINT NOT NULL COMMENT '所属考试活动ID',
                              `question_no` INT NOT NULL COMMENT '题号，如 1, 2, 3',
                              `content` TEXT NOT NULL COMMENT '题目内容（OCR识别或手动输入）',
                              `answer` VARCHAR(500) NOT NULL COMMENT '标准答案，如“A”或“y=x^2”',
                              `score` DECIMAL(5,2) NOT NULL COMMENT '本题分值，如 5.00',
                              `type` TINYINT NOT NULL COMMENT '题型：1-单选，2-多选，3-判断，4-填空，5-问答',
                              `image_url` VARCHAR(500) COMMENT '题目截图路径（若OCR无法提取文本）',
                              `knowledge_point_id` BIGINT COMMENT '关联知识点ID，指向 knowledge_point 表',
                              `difficulty` TINYINT DEFAULT 1 COMMENT '难度等级：1-简单，2-中等，3-困难',
                              `cognitive_complexity` TINYINT DEFAULT NULL,
                              `deleted` TINYINT(1) DEFAULT 0,
                              `create_time` DATETIME DEFAULT CURRENT_TIMESTAMP,
                              `update_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP

) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='题目表，每个题目关联一个知识点（后续可扩展多知识点）';

CREATE TABLE `t_mistake_item` (
                                  `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '错题记录ID',
                                  `tenant_id` BIGINT DEFAULT NULL COMMENT '租户ID',
                                  `student_id` BIGINT NOT NULL COMMENT '学生ID',
                                  `question_id` BIGINT NOT NULL COMMENT '题目ID',
                                  `practice_id` BIGINT DEFAULT NULL COMMENT '首次答错所在练习ID',
                                  `subject` VARCHAR(50) DEFAULT NULL COMMENT '学科编码，同试卷学科',
                                  `knowledge_point_id` BIGINT DEFAULT NULL COMMENT '知识点ID，为空时只做题目级判定',
                                  `knowledge_point_name` VARCHAR(100) DEFAULT NULL COMMENT '知识点名称快照',
                                  `first_wrong_time` DATETIME NOT NULL COMMENT '首次答错时间，判定与排期的锚点',
                                  `state` VARCHAR(20) NOT NULL DEFAULT 'pending' COMMENT '复习状态：pending-待巩固，reviewing-复习中，fixed-已修正，dormant-休眠',
                                  `fixed_at` DATETIME DEFAULT NULL COMMENT '最近一次转为已修正的时间',
                                  `dormant_at` DATETIME DEFAULT NULL COMMENT '最近一次进入休眠的时间',
                                  `last_review_at` DATETIME DEFAULT NULL COMMENT '最近一次提交复习结果的时间',
                                  `relapse_count` INT NOT NULL DEFAULT 0 COMMENT '答错复发次数',
                                  `created_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                                  `updated_time` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                                  PRIMARY KEY (`id`),
                                  UNIQUE KEY `uk_mistake_student_question` (`student_id`, `question_id`),
                                  KEY `idx_mistake_student_state` (`student_id`, `state`),
                                  KEY `idx_mistake_tenant_state` (`tenant_id`, `state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='错题集复习状态表，一条错题一条记录';

CREATE TABLE `t_mistake_review_log` (
                                        `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '复习事件ID',
                                        `mistake_id` BIGINT NOT NULL COMMENT '错题记录ID，指向 t_mistake_item',
                                        `student_id` BIGINT NOT NULL COMMENT '学生ID',
                                        `tenant_id` BIGINT DEFAULT NULL COMMENT '租户ID',
                                        `stage` VARCHAR(20) NOT NULL COMMENT '复习阶段：w1_morning-w1_noon-w1_evening-w2-w3-w4-monthly',
                                        `action` VARCHAR(20) NOT NULL COMMENT '复习动作：self_test-原题自测，variant-同类题，acceptance-W4验收，monthly_recap-月末回归',
                                        `result` VARCHAR(20) NOT NULL COMMENT '复习结果：smooth-顺畅，stuck-卡住，wrong-答错',
                                        `corrected` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '本次是否答对：0-否，1-是',
                                        `answered_at` DATETIME NOT NULL COMMENT '本次复习提交时间',
                                        `created_time` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                                        PRIMARY KEY (`id`),
                                        KEY `idx_mistake_log_mistake_time` (`mistake_id`, `answered_at`),
                                        KEY `idx_mistake_log_student_time` (`student_id`, `answered_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='错题复习事件流水，月末回归与复发统计依赖此表';