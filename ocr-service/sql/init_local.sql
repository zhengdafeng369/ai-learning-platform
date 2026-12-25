create table distributors
(
    id   int auto_increment
        primary key,
    name varchar(255) null
);

create table agencies
(
    id             int auto_increment
        primary key,
    name           varchar(255) null,
    distributor_id int          null,
    constraint agencies_ibfk_1
        foreign key (distributor_id) references distributors (id)
);

create index distributor_id
    on agencies (distributor_id);

create index ix_agencies_id
    on agencies (id);

create index ix_distributors_id
    on distributors (id);

create table t_attendance_record
(
    id                bigint auto_increment comment '考勤ID'
        primary key,
    schedule_id       bigint                             not null comment '排课ID',
    course_id         bigint                             not null comment '课程ID',
    student_id        bigint                             not null comment '学生ID',
    attendance_status tinyint  default 1                 null comment '出勤状态：1、正常，2、迟到，3、缺勤，4、请假，5、早退',
    sign_in_time      datetime                           null comment '签到时间',
    sign_out_time     datetime                           null comment '签退时间',
    leave_reason      varchar(500)                       null comment '请假原因',
    teacher_remark    varchar(500)                       null comment '教师备注',
    create_time       datetime default CURRENT_TIMESTAMP null comment '创建时间',
    constraint uk_schedule_student
        unique (schedule_id, student_id)
)
    comment '课程考勤记录表';

create index idx_schedule_id
    on t_attendance_record (schedule_id);

create index idx_student_id
    on t_attendance_record (student_id);

create table t_class
(
    id                     bigint auto_increment comment '班级ID'
        primary key,
    tenant_id              bigint         default 0                 null comment '租户ID',
    class_name             varchar(100)                             not null comment '班级名称',
    class_code             varchar(50)                              null comment '班级编码',
    grade_code             varchar(50)                              null comment '年级编码：G1、一年级  G2、 二年级 ... C1、初一 C2、初二 H1、高一',
    class_type             tinyint        default 1                 null comment '班级类型：1、 普通班 2、VIP班 3、一对一 4、 直播班  5、 AI训练班',
    head_teacher_code      bigint                                   null comment '班主任用户ID',
    assistant_teacher_code bigint                                   null comment '助教老师ID',
    max_student_count      int            default 0                 null comment '最大学生人数',
    current_student_count  int            default 0                 null comment '当前学生人数',
    start_date             date                                     null comment '开班日期',
    end_date               date                                     null comment '结课日期',
    class_schedule         varchar(500)                             null comment '课程时间安排',
    classroom              varchar(100)                             null comment '教室名称',
    cover_image            varchar(500)                             null comment '班级封面图',
    description            text                                     null comment '班级介绍',
    status                 tinyint        default 1                 null comment '班级状态： 0、已停用 1、正常 2、已结课',
    deleted                tinyint(1)     default 0                 null comment '逻辑删除标记 0、未删除 1、已删除',
    remark                 varchar(500)                             null comment '备注信息',
    create_by              bigint                                   null comment '创建人ID',
    create_time            datetime       default CURRENT_TIMESTAMP null comment '创建时间',
    update_by              bigint                                   null comment '更新人code',
    update_time            datetime       default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间',
    course_name            varchar(100)                             null comment '课程名称',
    course_type            varchar(50)                              null comment '课程类型',
    hourly_rate            decimal(10, 2)                           null comment '课时费',
    class_fee              decimal(10, 2) default 0.00              null comment '班主任带班费（每带一个班的固定报酬）',
    constraint class_code
        unique (class_code)
)
    comment '班级信息表';

create index idx_grade_code
    on t_class (grade_code);

create index idx_head_teacher_id
    on t_class (head_teacher_code);

create index idx_tenant_id
    on t_class (tenant_id);

create table t_class_record
(
    id                  bigint auto_increment comment '上课记录ID'
        primary key,
    schedule_id         bigint                             not null comment '排课ID',
    teacher_id          bigint                             not null comment '授课老师ID',
    org_id              bigint                             null comment '机构ID',
    actual_start_time   datetime                           null comment '实际上课时间',
    actual_end_time     datetime                           null comment '实际下课时间',
    actual_duration     int      default 0                 null comment '实际课时(分钟)',
    teaching_summary    text                               null comment '课堂总结',
    teaching_progress   text                               null comment '教学进度',
    key_points          text                               null comment '课堂重点',
    difficult_points    text                               null comment '课堂难点',
    classroom_feedback  text                               null comment '课堂反馈',
    homework_assigned   text                               null comment '布置作业',
    teacher_remark      text                               null comment '教师备注',
    ai_analysis_status  tinyint  default 0                 null comment 'AI分析状态：0、未分析，1、已分析 ',
    recording_url       varchar(500)                       null comment '课堂录播地址',
    attachment_url      varchar(500)                       null comment '课件附件',
    create_time         datetime default CURRENT_TIMESTAMP null comment '创建时间',
    class_id            bigint                             null comment '班级ID',
    plan_date           date                               null comment '计划日期',
    hourly_rate         decimal(10, 2)                     null comment '课时费',
    created_at          datetime                           null comment '创建时间',
    course_name         varchar(100)                       null comment '课程名称',
    course_date         date                               null comment '上课日期',
    week_day            int                                null comment '星期几',
    start_time          varchar(10)                        null comment '计划开始时间',
    end_time            varchar(10)                        null comment '计划结束时间',
    status              tinyint                            null comment '0待上课 1已签到 2已完成 3课程取消 4学生请假 5老师请假',
    tenant_id           bigint   default 0                 null,
    deleted             tinyint  default 0                 null,
    update_time         datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    original_date       date                               null comment '原定上课日期',
    original_start_time varchar(10)                        null comment '原定开始时间',
    original_end_time   varchar(10)                        null comment '原定结束时间',
    original_teacher_id bigint                             null comment '原定教师ID',
    original_classroom  varchar(100)                       null comment '原定教室',
    reschedule_reason   varchar(500)                       null comment '调课原因',
    reschedule_time     datetime                           null comment '调课操作时间',
    student_id          bigint                             null comment '学生ID',
    student_name        varchar(50)                        null comment '学生姓名',
    performance         varchar(20)                        null comment '课堂表现：优秀/良好/一般/需加强',
    homework_done       tinyint  default 0                 null comment '作业完成 0未完成 1已完成',
    operate_type        varchar(20)                        null comment '操作类型：SIGN/COMPLETE/CANCEL/LEAVE/RESCHEDULE',
    operate_reason      varchar(500)                       null comment '操作原因',
    operate_by          bigint                             null comment '操作人ID',
    operate_time        datetime                           null comment '操作时间'
)
    comment '上课记录表';

create index idx_schedule_id
    on t_class_record (schedule_id);

create index idx_teacher_id
    on t_class_record (teacher_id);

create table t_class_user
(
    id          bigint auto_increment comment '关系ID'
        primary key,
    class_id    bigint                             not null comment '班级ID',
    user_id     bigint                             not null comment '用户ID（学生或教师）',
    user_type   varchar(20)                        not null comment '用户类型：STUDENT / TEACHER',
    role_type   varchar(20)                        null comment '角色类型：HEAD_TEACHER-班主任 / ASSISTANT_TEACHER-助教 / STUDENT-学生',
    status      tinyint  default 1                 null comment '状态：1-在读/在职 0-已离开',
    join_time   datetime                           null comment '加入时间',
    leave_time  datetime                           null comment '离开时间',
    tenant_id   bigint   default 0                 null comment '租户ID',
    create_time datetime default CURRENT_TIMESTAMP null,
    update_time datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP
)
    comment '班级用户关联表（学生+教师）';

create index idx_class_id
    on t_class_user (class_id);

create index idx_user_id
    on t_class_user (user_id);

create table t_course
(
    id                    bigint auto_increment comment '课程ID'
        primary key,
    course_name           varchar(200)                             not null comment '课程名称',
    course_code           varchar(64)                              null comment '课程编码',
    org_id                bigint                                   not null comment '所属机构ID',
    subject_code          varchar(50)                              null comment '科目编码：CHINESE、语文，MATH、数学，ENGLISH、英语，PHYSICS、物理，CHEMISTRY、化学',
    grade_code            varchar(50)                              null comment '适用年级',
    course_type           tinyint        default 1                 null comment '课程类型：1、小班课，2、一对一，3、直播课，4、录播课，5、AI课程',
    teacher_id            bigint                                   null comment '主讲老师ID',
    assistant_teacher_id  bigint                                   null comment '助教老师ID',
    total_hours           decimal(6, 2)  default 0.00              null comment '总课时',
    lesson_count          int            default 0                 null comment '总课次数',
    price                 decimal(10, 2) default 0.00              null comment '课程价格',
    max_student_count     int            default 0                 null comment '最大学生数',
    current_student_count int            default 0                 null comment '当前学生数',
    start_date            date                                     null comment '开课日期',
    end_date              date                                     null comment '结课日期',
    cover_image           varchar(500)                             null comment '课程封面',
    description           text                                     null comment '课程介绍',
    status                tinyint        default 1                 null comment '状态：0、已停用，1、招生中，2、进行中，3、已结课',
    deleted               tinyint(1)     default 0                 null comment '逻辑删除标记 0、未删除 1、已删除',
    create_by             bigint                                   null comment '创建人',
    create_time           datetime       default CURRENT_TIMESTAMP null comment '创建时间',
    update_by             bigint                                   null comment '更新人',
    update_time           datetime       default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间',
    constraint course_code
        unique (course_code)
)
    comment '课程信息表';

create table t_course_schedule
(
    id                bigint auto_increment comment '排课ID'
        primary key,
    student_id        bigint                                   null,
    teacher_id        bigint                                   not null comment '教师ID',
    class_id          bigint                                   null comment '班级ID',
    course_name       varchar(100)                             not null comment '课程名称',
    course_type       varchar(50)    default '一对一'          null comment '课程类型',
    week_day          int                                      not null comment '星期 1-7',
    start_time        varchar(10)                              not null comment '开始时间 HH:mm',
    end_time          varchar(10)                              not null comment '结束时间 HH:mm',
    hourly_rate       decimal(10, 2) default 0.00              null comment '课时费单价',
    classroom         varchar(100)                             null comment '教室',
    start_date        date                                     null comment '开始日期',
    end_date          date                                     null comment '结束日期',
    status            tinyint        default 1                 null comment '状态 1进行中 0已结束',
    tenant_id         bigint         default 0                 null comment '租户ID',
    deleted           tinyint        default 0                 null comment '逻辑删除',
    create_time       datetime       default CURRENT_TIMESTAMP null,
    update_time       datetime       default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    plan_date         date                                     null comment '计划上课日期',
    leave_student_ids varchar(500)                             null comment '请假学生ID，逗号分隔',
    operate_reason    varchar(500)                             null comment '操作原因（请假/调课/取消）',
    operate_type      varchar(20)                              null comment '操作类型：LEAVE/RESCHEDULE/CANCEL',
    operate_time      datetime                                 null comment '操作时间',
    operate_by        bigint                                   null comment '操作人ID'
)
    comment '课程排课表';

create index idx_student
    on t_course_schedule (student_id);

create index idx_teacher
    on t_course_schedule (teacher_id);

create index idx_tenant
    on t_course_schedule (tenant_id);

create table t_course_student
(
    id                 bigint auto_increment comment '主键ID'
        primary key,
    course_id          bigint                                  not null comment '课程ID',
    student_code       varchar(32)                             not null comment '学生ID',
    org_id             bigint                                  null comment '机构ID',
    enroll_time        datetime      default CURRENT_TIMESTAMP null comment '报名时间',
    source_type        tinyint       default 1                 null comment '来源：1、正常报名，2、机构分配，3、AI推荐',
    pay_status         tinyint       default 0                 null comment '缴费状态：0、未缴费，1、已缴费，2、已退款',
    learning_status    tinyint       default 1                 null comment '学习状态：1、学习中，2、已结课，3、已退课',
    progress           decimal(5, 2) default 0.00              null comment '学习进度(%)',
    total_attend_count int           default 0                 null comment '累计出勤次数',
    absent_count       int           default 0                 null comment '缺勤次数',
    leave_count        int           default 0                 null comment '请假次数',
    create_time        datetime      default CURRENT_TIMESTAMP null comment '创建时间',
    constraint uk_course_student
        unique (course_id, student_code)
)
    comment '课程学生关联表';

create index idx_course_id
    on t_course_student (course_id);

create index idx_student_id
    on t_course_student (student_code);

create table t_exam_result
(
    id               bigint auto_increment comment '汇总ID'
        primary key,
    exam_activity_id bigint                     not null comment '考试活动ID',
    student_code     varchar(32)                not null comment '学生ID',
    total_score      decimal(5, 2) default 0.00 null comment '总分',
    correct_rate     decimal(5, 2) default 0.00 null comment '正确率（百分比），如 85.50',
    deleted          int                        null,
    ranking          int                        null comment '班级排名',
    submit_time      datetime                   null comment '提交批改完成时间',
    create_time      datetime                   null,
    update_time      datetime                   null,
    constraint uk_exam_student
        unique (exam_activity_id, student_code)
)
    comment '考试成绩汇总，便于快速查询和排名';

create table t_exercise_paper
(
    id             bigint auto_increment comment '练习卷ID'
        primary key,
    student_code   varchar(32)                        not null comment '学生ID（个人专属）或班级ID（班级共用）',
    type           tinyint                            not null comment '类型：1-日常练习，2-专项突破，3-模拟测试',
    title          varchar(200)                       null comment '练习标题，如“二次函数专项练习”',
    based_on       varchar(100)                       null comment '基于的数据来源，如“错误知识点：二次函数；难度中等”',
    questions      text                               null comment '题目ID列表，JSON格式：[1,2,3]',
    total_score    decimal(5, 2)                      null comment '总分',
    create_time    datetime default CURRENT_TIMESTAMP null,
    status         tinyint  default 1                 null comment '状态：1-待完成，2-已完成',
    completed_time datetime                           null comment '完成时间',
    score          decimal(5, 2)                      null comment '实际得分'
)
    comment '系统生成的练习题或测试卷，可针对学生薄弱点自动出题';

create index idx_student
    on t_exercise_paper (student_code);

create table t_fee_standard
(
    id          bigint auto_increment comment '收费标准ID'
        primary key,
    course_type varchar(50)                           not null comment '课程类型：一对一/小班/大班/自习',
    course_name varchar(100)                          not null comment '课程名称',
    price_type  varchar(50)                           not null comment '收费方式：课时/月/学期/年',
    price       decimal(10, 2)                        not null comment '价格',
    unit        varchar(50) default '元/课时'         null comment '单位',
    status      tinyint     default 1                 null comment '状态 1启用 0停用',
    tenant_id   bigint      default 0                 null comment '租户ID',
    deleted     tinyint     default 0                 null comment '逻辑删除',
    create_time datetime    default CURRENT_TIMESTAMP null,
    update_time datetime    default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP
)
    comment '收费标准表';

create table t_knowledge_mastery
(
    id                 bigint auto_increment comment '记录ID'
        primary key,
    student_code       varchar(32)                             not null comment '学生ID',
    knowledge_point_id bigint                                  not null comment '知识点ID',
    mastery_level      decimal(5, 2) default 0.00              null comment '掌握度（0-100），如 75.50',
    tenant_id          varchar(32)                             null,
    total_questions    int           default 0                 null comment '累计涉及该知识点的题目数',
    correct_count      int           default 0                 null comment '累计正确次数',
    last_exam_time     datetime                                null comment '最后一次涉及该知识点的考试时间',
    trend              tinyint                                 null comment '掌握度变化趋势：-1-下降，0-平稳，1-上升',
    update_time        datetime      default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '最近更新时间',
    constraint uk_student_kp
        unique (student_code, knowledge_point_id)
)
    comment '学生知识点掌握度，用于动态跟踪学习效果';

create index idx_student
    on t_knowledge_mastery (student_code);

create table t_knowledge_point
(
    id          bigint auto_increment comment '知识点ID'
        primary key,
    grade       varchar(20)                          null comment '年级（如：初一、高一）',
    name        varchar(100)                         not null comment '知识点名称',
    code        varchar(50)                          null comment '知识点编码（便于导入）',
    parent_id   bigint     default 0                 null comment '父知识点ID，0表示根节点',
    subject     varchar(20)                          null comment '学科（如Math, Chinese）',
    level       tinyint    default 1                 null comment '层级：1学科，2章，3节，4知识点',
    sort_order  int        default 0                 null comment '排序号',
    description text                                 null comment '详细描述',
    status      tinyint    default 1                 null comment '状态：0禁用，1启用',
    create_time datetime   default CURRENT_TIMESTAMP null,
    update_time datetime   default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    deleted     tinyint(1) default 0                 null,
    tenant_id   bigint                               null comment '租户ID',
    constraint uk_name_subject_tenant
        unique (name, subject, tenant_id)
)
    comment '知识点表';

create index idx_parent
    on t_knowledge_point (parent_id);

create index idx_subject
    on t_knowledge_point (subject);

create table t_learning_feedback
(
    id             bigint auto_increment
        primary key,
    student_code   varchar(32)                        not null,
    feedback_type  tinyint                            null comment '反馈类型：1-知识点薄弱提醒，2-错题练习推荐',
    content        varchar(500)                       null comment '反馈内容，如“您在二次函数上掌握度较低，建议练习相关题目”',
    generated_time datetime default CURRENT_TIMESTAMP null,
    read_status    tinyint  default 0                 null comment '是否已读'
)
    comment '学习反馈建议';

create index idx_student
    on t_learning_feedback (student_code);

create table t_lesson_summary
(
    id                bigint auto_increment
        primary key,
    schedule_id       bigint                             null comment '排课计划ID',
    class_id          bigint                             not null,
    course_date       date                               not null,
    teaching_summary  text                               null comment '教学内容',
    homework_assigned text                               null comment '课后作业',
    teacher_remark    varchar(500)                       null comment '教师备注',
    status            tinyint  default 0                 null comment '0进行中 1已完成',
    tenant_id         bigint   default 0                 null,
    create_time       datetime default CURRENT_TIMESTAMP null,
    update_time       datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP
)
    comment '课程总结表';

create table t_mistake_notebook
(
    id               bigint auto_increment comment '错题记录ID'
        primary key,
    student_code     varchar(32)                          not null comment '学生ID',
    create_time      datetime                             null,
    question_id      bigint                               not null comment '题目ID',
    exam_activity_id bigint                               not null comment '来源考试活动ID',
    student_answer   varchar(1000)                        null comment '当时错误答案',
    error_reason     varchar(200)                         null comment '错误原因',
    error_type       tinyint                              null comment '错误类型',
    correction_count int        default 0                 null comment '已订正次数',
    mastered         tinyint(1) default 0                 null comment '是否已掌握（0-未掌握，1-已掌握）',
    add_time         datetime   default CURRENT_TIMESTAMP null comment '添加时间',
    update_time      datetime   default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP
)
    comment '错题本，记录学生错题，用于后续练习';

create index idx_mastered
    on t_mistake_notebook (mastered);

create index idx_student
    on t_mistake_notebook (student_code);

create table t_org
(
    id                bigint auto_increment comment '机构ID'
        primary key,
    org_name          varchar(200)                         not null comment '机构名称',
    org_code          varchar(64)                          not null comment '机构唯一编码',
    short_name        varchar(100)                         null comment '机构简称',
    org_type          tinyint    default 1                 null comment '机构类型:1、教培机构 2、学校 3、工作室 4、个人教师',
    logo              varchar(500)                         null comment '机构Logo',
    contact_name      varchar(64)                          null comment '机构联系人',
    contact_phone     varchar(20)                          null comment '机构联系电话',
    contact_email     varchar(100)                         null comment '机构联系邮箱',
    province          varchar(50)                          null comment '省份',
    city              varchar(50)                          null comment '城市',
    district          varchar(50)                          null comment '区县',
    address           varchar(255)                         null comment '详细地址',
    longitude         decimal(10, 6)                       null comment '经度',
    latitude          decimal(10, 6)                       null comment '纬度',
    license_no        varchar(100)                         null comment '营业执照编号',
    legal_person      varchar(64)                          null comment '法人姓名',
    expire_time       datetime                             null comment '机构服务到期时间',
    max_teacher_count int        default 0                 null comment '最大教师数量限制',
    max_student_count int        default 0                 null comment '最大学生数量限制',
    storage_size      bigint     default 0                 null comment '存储空间大小限制(MB)',
    used_storage_size bigint     default 0                 null comment '已使用存储空间(MB)',
    version_type      tinyint    default 1                 null comment '套餐版本：1、 基础版 2、 专业版 3、 企业版',
    status            tinyint    default 1                 null comment '状态：0、 禁用 1、 正常 2、 已过期',
    deleted           tinyint(1) default 0                 null comment '逻辑删除标记 0、未删除 1、已删除',
    remark            varchar(500)                         null comment '备注信息',
    create_by         bigint                               null comment '创建人ID',
    create_time       datetime   default CURRENT_TIMESTAMP null comment '创建时间',
    update_by         bigint                               null comment '更新人ID',
    update_time       datetime   default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间',
    constraint org_code
        unique (org_code)
)
    comment '机构信息表';

create index idx_contact_phone
    on t_org (contact_phone);

create index idx_org_code
    on t_org (org_code);

create index idx_status
    on t_org (status);

create table t_package
(
    id             bigint auto_increment comment '套餐ID'
        primary key,
    package_name   varchar(50)                        not null comment '套餐名称',
    package_code   varchar(50)                        null comment '套餐编码',
    student_limit  int      default 10                null comment '学生上限',
    teacher_limit  int      default 2                 null comment '教师上限',
    api_call_limit int      default 1000              null comment 'API月调用上限',
    storage_limit  int      default 1024              null comment '存储上限(MB)',
    price_month    decimal(10, 2)                     null comment '月费',
    price_year     decimal(10, 2)                     null comment '年费',
    features       varchar(500)                       null comment '功能权限JSON',
    status         tinyint  default 1                 null comment '状态 1上架 0下架',
    sort_order     int      default 0                 null comment '排序',
    create_time    datetime default CURRENT_TIMESTAMP null,
    tenant_id      bigint   default 0                 null,
    update_time    datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    deleted        tinyint  default 0                 null comment '逻辑删除'
)
    comment '套餐模板表';

create table t_practice
(
    id            bigint auto_increment
        primary key,
    student_code  varchar(50)                        not null,
    title         varchar(200)                       not null,
    subject       varchar(50)                        not null,
    total_score   decimal(7, 2)                      null,
    student_score decimal(5, 2)                      null comment '学生得分',
    correct_count int                                null comment '正确题数',
    wrong_count   int                                null comment '错误题数',
    status        tinyint  default 0                 null,
    result        json                               null,
    error_msg     varchar(500)                       null,
    retry_count   int      default 0                 null,
    create_time   datetime default CURRENT_TIMESTAMP null,
    update_time   datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    user_id       bigint                             null comment '上传用户ID',
    finish_time   datetime                           null comment '完成时间',
    tenant_id     bigint                             null comment '租户ID',
    deleted       tinyint  default 0                 null comment '逻辑删除',
    blank_count   int      default 0                 null comment '未作答数',
    failed_pages  varchar(255)                       null comment '失败页序号',
    rerun_question_id bigint                         null comment '待重新批改的题目 ID',
    graded_before tinyint  default 0                 null comment '是否已批改过：0否，1是'
);

create index idx_status_create
    on t_practice (status, create_time);

create table t_practice_image
(
    id          bigint auto_increment
        primary key,
    practice_id bigint                             not null,
    image_type  tinyint                            not null,
    file_path   varchar(500)                       not null,
    file_name   varchar(200)                       not null,
    file_size   bigint                             null,
    sort_order  int      default 0                 null,
    create_time datetime default CURRENT_TIMESTAMP null,
    tenant_id   bigint   default 0                 not null comment '租户ID',
    constraint t_practice_image_ibfk_1
        foreign key (practice_id) references t_practice (id)
);

create index practice_id
    on t_practice_image (practice_id);

create table t_question
(
    id                 bigint auto_increment comment '题目ID'
        primary key,
    exam_activity_id   bigint                               not null comment '所属考试活动ID',
    question_no        int                                  not null comment '题号，如 1, 2, 3',
    content            text                                 not null comment '题目内容（OCR识别或手动输入）',
    answer             varchar(500)                         not null comment '标准答案，如“A”或“y=x^2”',
    solution_steps     text                                null comment '解题步骤(JSON数组字符串)',
    score              decimal(5, 2)                        null comment '原卷标注分值，无法确认时为 NULL',
    type               tinyint                              not null comment '题型：1-单选，2-多选，3-判断，4-填空，5-问答',
    image_url          varchar(500)                         null comment '题目截图路径（若OCR无法提取文本）',
    knowledge_point_id bigint                               null comment '关联知识点ID，指向 knowledge_point 表',
    difficulty         tinyint    default 1                 null comment '难度等级：1-简单，2-中等，3-困难',
    deleted            tinyint(1) default 0                 null,
    create_time        datetime   default CURRENT_TIMESTAMP null,
    update_time        datetime   default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    global_id          varchar(64)                          null comment '全局唯一标识 p{page}_q{no}',
    page_no            int        default 0                 null comment '页码，从0开始',
    crop_path          varchar(512)                         null comment '切片文件路径',
    figure_paths JSON NULL COMMENT '题目原图配图路径',
    question_key        varchar(191)                         null comment '整卷唯一题号键（分层题）',
    scope_path          JSON                                 null comment '卷面作用域路径'
)
    comment '题目表，每个题目关联一个知识点（后续可扩展多知识点）';

create table t_question_knowledge
(
    id            bigint auto_increment comment '关联ID'
        primary key,
    question_id   bigint                               not null comment '题目ID（t_question.id）',
    knowledge_id  bigint                               not null comment '知识点ID（t_knowledge_point.id）',
    is_primary    tinyint    default 0                 null comment '是否主知识点：0否，1是',
    mastery_level varchar(32)                          null comment '掌握程度：熟练掌握/基本掌握/部分掌握/未掌握',
    tenant_id     bigint                               null comment '租户ID',
    status        tinyint    default 1                 null comment '状态：0禁用，1启用',
    create_time   datetime   default CURRENT_TIMESTAMP null,
    update_time   datetime   default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    deleted       tinyint(1) default 0                 null,
    constraint uk_question_knowledge
        unique (question_id, knowledge_id)
)
    comment '题目知识点关联表';

create index idx_question_knowledge_knowledge
    on t_question_knowledge (knowledge_id);

create index idx_question_knowledge_question
    on t_question_knowledge (question_id);

create index idx_question_knowledge_tenant
    on t_question_knowledge (tenant_id);

create table t_role
(
    id          bigint auto_increment comment '角色ID'
        primary key,
    role_name   varchar(50)                          not null comment '角色名称',
    role_code   varchar(50)                          not null comment '角色编码（如 SUPER_ADMIN）',
    status      tinyint    default 1                 null comment '状态：0禁用 1正常',
    remark      varchar(200)                         null comment '备注',
    deleted     tinyint(1) default 0                 null comment '逻辑删除',
    create_time datetime   default CURRENT_TIMESTAMP null,
    update_time datetime   default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    create_by   bigint                               null,
    update_by   bigint                               null,
    constraint role_code
        unique (role_code)
)
    comment '角色表';

create table t_role_menu
(
    id      bigint auto_increment
        primary key,
    role_id bigint not null comment '角色ID',
    menu_id bigint not null comment '菜单ID',
    constraint uk_role_menu
        unique (role_id, menu_id)
)
    comment '角色菜单关联表';

create table t_student_answer
(
    id                    bigint auto_increment comment '明细ID'
        primary key,
    exam_activity_id      bigint                                  not null comment '考试活动ID',
    student_code          varchar(32)                             not null comment '学生ID',
    question_id           bigint                                  not null comment '题目ID',
    student_answer        varchar(1000)                           null comment '学生答案（OCR识别文本）',
    is_correct            tinyint                                 null,
    obtain_score          decimal(5, 2) default 0.00              null comment '本题得分',
    error_reason          varchar(200)                            null comment '错误原因（人工/自动标记），如“知识点未掌握”、“计算失误”',
    error_type            tinyint                                 null comment '错误类型：1-知识点错误，2-粗心，3-审题不清，4-时间不足，5-其他',
    knowledge_points      text                                    null comment '涉及知识点(JSON数组)',
    solution_steps        text                                    null comment '标准解题步骤(JSON数组)',
    alternative_solutions text                                    null comment '其他解法(JSON数组)',
    feedback              text                                    null comment '个性化学习建议',
    create_time           datetime      default CURRENT_TIMESTAMP null,
    update_time           datetime                                null,
    grade_status          varchar(16)                             null comment 'correct/wrong/blank'
)
    comment '学生每道题的答题明细，记录对错、得分和错误原因';

create index idx_exam_student
    on t_student_answer (exam_activity_id, student_code);

create index idx_question
    on t_student_answer (question_id);

create table t_student_info
(
    id          bigint auto_increment comment '学生扩展ID'
        primary key,
    user_id     bigint                             not null comment '用户ID，关联t_user.id',
    grade       varchar(50)                        null comment '年级',
    address     varchar(255)                       null comment '家庭地址',
    join_time   datetime                           null comment '加入时间',
    tenant_id   bigint   default 0                 null comment '租户ID',
    deleted     tinyint  default 0                 null comment '逻辑删除',
    create_time datetime default CURRENT_TIMESTAMP null,
    update_time datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    constraint uk_user_id
        unique (user_id)
)
    comment '学生扩展信息表';

create index idx_tenant_id
    on t_student_info (tenant_id);

create table t_student_parent
(
    id                bigint auto_increment comment '主键ID'
        primary key,
    student_id        bigint                             not null comment '学生用户ID',
    parent_id         bigint                             not null comment '家长用户ID',
    relation_type     tinyint                            not null comment '与学生关系：1、父亲 2、母亲 3、爷爷 4、奶奶 5、外公 6、外婆 7、其他监护人',
    is_primary        tinyint  default 0                 null comment ' 是否主联系人： 0、否 1、是  ',
    emergency_contact tinyint  default 0                 null comment ' 是否紧急联系人： 0、否 1、是  ',
    bind_status       tinyint  default 1                 null comment '绑定状态： 0、已解绑 1、正常',
    bind_time         datetime default CURRENT_TIMESTAMP null comment '绑定时间',
    unbind_time       datetime                           null comment '解绑时间',
    remark            varchar(255)                       null comment '备注信息',
    create_by         bigint                             null comment '创建人ID',
    create_time       datetime default CURRENT_TIMESTAMP null comment '创建时间',
    update_by         bigint                             null comment '更新人ID',
    update_time       datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间',
    constraint uk_student_parent
        unique (student_id, parent_id)
)
    comment '学生与家长关系表';

create index idx_parent_id
    on t_student_parent (parent_id);

create index idx_student_id
    on t_student_parent (student_id);

create table t_student_upload
(
    id                bigint auto_increment comment '上传记录ID'
        primary key,
    exam_activity_id  bigint                             not null comment '考试活动ID',
    student_id        bigint                             not null comment '学生ID，关联用户表',
    answer_file_paths text                               null comment '答题卡图片路径，多个用分号分隔，如“/path/1.png;/path/2.png”',
    upload_time       datetime default CURRENT_TIMESTAMP null comment '上传时间',
    status            tinyint  default 0                 null comment '批改状态：0-待批改，1-批改中，2-已批改',
    error_log         text                               null comment 'OCR或批改错误日志',
    constraint uk_exam_student
        unique (exam_activity_id, student_id)
)
    comment '学生答题卡上传记录';

create index idx_status
    on t_student_upload (status);

create table t_teacher_class
(
    id           bigint auto_increment comment '主键ID'
        primary key,
    teacher_code bigint                                  not null comment '老师用户ID',
    class_code   bigint                                  not null comment '班级ID',
    org_code     bigint                                  null comment '所属机构ID',
    subject_code varchar(50)                             null comment '授课科目：CHINESE 语文, MATH 数学, ENGLISH 英语, PHYSICS 物理, CHEMISTRY 化学',
    teacher_role tinyint       default 1                 null comment '教师角色： 1、主讲老师, 2、班主任 ,3、助教,4、代课老师',
    weekly_hours decimal(5, 2) default 0.00              null comment '每周课时数',
    join_time    datetime      default CURRENT_TIMESTAMP null comment '加入班级时间',
    leave_time   datetime                                null comment '离开班级时间',
    status       tinyint       default 1                 null comment '状态：0 已退出 1 正常',
    remark       varchar(255)                            null comment '备注信息',
    create_by    bigint                                  null comment '创建人code',
    create_time  datetime      default CURRENT_TIMESTAMP null comment '创建时间',
    update_by    bigint                                  null comment '更新人code',
    update_time  datetime      default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间',
    constraint uk_teacher_class_subject
        unique (teacher_code, class_code, subject_code)
)
    comment '老师与班级关系表';

create index idx_class_id
    on t_teacher_class (class_code);

create index idx_org_id
    on t_teacher_class (org_code);

create index idx_teacher_id
    on t_teacher_class (teacher_code);

create table t_teacher_info
(
    id            bigint auto_increment comment '主键ID'
        primary key,
    user_id       bigint            not null comment '用户ID，关联t_user.id',
    subject       varchar(50)       null comment '任教科目',
    base_salary   int     default 0 null comment '基本工资（元）',
    hourly_rate   int     default 0 null comment '课时费（元/课时）',
    student_count int     default 0 null comment '学生数量',
    course_count  int     default 0 null comment '课时数量',
    join_time     datetime          null comment '入职时间',
    tenant_id     bigint  default 0 null comment '租户ID',
    deleted       tinyint default 0 null comment '逻辑删除',
    create_time   datetime          null comment '创建时间',
    update_time   datetime          null comment '更新时间',
    constraint uk_user_id
        unique (user_id)
)
    comment '教师信息扩展表';

create table t_teacher_student
(
    id             bigint auto_increment comment '主键ID'
        primary key,
    teacher_code   bigint                             not null comment '老师用户ID',
    student_code   bigint                             not null comment '学生用户ID',
    org_code       bigint                             null comment '所属机构ID',
    class_code     bigint                             null comment '所属班级ID',
    subject_code   varchar(50)                        null comment '教学科目编码：CHINESE = 语文、 MATH = 数学、ENGLISH = 英语、PHYSICS = 物理、CHEMISTRY = 化学',
    relation_type  tinyint  default 1                 null comment '关系类型： 1、主讲老师 2、辅导老师 3、班主任 4、助教 5、代课老师',
    start_time     datetime                           null comment '开始教学时间',
    end_time       datetime                           null comment '结束教学时间',
    bind_status    tinyint  default 1                 null comment ' 状态： 0、已结束 1、正常 ',
    lesson_count   int      default 0                 null comment '累计授课次数',
    total_duration int      default 0                 null comment '累计授课时长(分钟)',
    remark         varchar(255)                       null comment '备注信息',
    create_by      bigint                             null comment '创建人ID',
    create_time    datetime default CURRENT_TIMESTAMP null comment '创建时间',
    update_by      bigint                             null comment '更新人ID',
    update_time    datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间',
    constraint uk_teacher_student_subject
        unique (teacher_code, student_code, subject_code)
)
    comment '老师与学生关系表';

create index idx_class_id
    on t_teacher_student (class_code);

create index idx_org_id
    on t_teacher_student (org_code);

create index idx_student_id
    on t_teacher_student (student_code);

create index idx_teacher_id
    on t_teacher_student (teacher_code);

create table t_tenant
(
    id             bigint auto_increment comment '租户ID'
        primary key,
    tenant_name    varchar(100)                         not null comment '租户名称',
    tenant_code    varchar(50)                          not null comment '租户编码',
    contact_name   varchar(50)                          null comment '联系人',
    contact_phone  varchar(30)                          null,
    contact_email  varchar(100)                         null,
    address        varchar(255)                         null,
    status         tinyint    default 1                 null comment '状态（0禁用 1正常）',
    expire_time    datetime                             null comment '租约到期时间',
    remark         varchar(500)                         null comment '备注',
    deleted        tinyint(1) default 0                 null comment '逻辑删除',
    create_time    datetime   default CURRENT_TIMESTAMP null,
    update_time    datetime   default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    create_by      bigint                               null,
    update_by      bigint                               null,
    package_id     bigint                               null comment '当前套餐ID，关联t_package表',
    student_limit  int        default 10                null comment '学生数量上限',
    teacher_limit  int        default 2                 null comment '教师数量上限',
    api_call_limit int        default 1000              null comment '每月API调用上限',
    api_call_used  int        default 0                 null comment '本月已用API次数',
    storage_limit  int        default 1024              null comment '存储空间上限(MB)',
    logo_url       varchar(500)                         null comment '机构Logo地址',
    province       varchar(50)                          null comment '省份',
    city           varchar(50)                          null comment '城市',
    district       varchar(50)                          null comment '区县',
    constraint tenant_code
        unique (tenant_code)
)
    comment '租户表';

create table t_token_usage
(
    id                bigint auto_increment comment '主键'
        primary key,
    practice_id       bigint                                not null comment '关联 t_practice.id',
    stage             varchar(32)                           not null comment '环节: correction(批改)/judge(AI裁判)/answer_match(答题卡兜底)/vision_figure(图形描述)/vision_handwriting(手写提取)/vision_e2e(端到端)',
    model             varchar(64) default ''                not null comment '模型名(如 deepseek-chat / deepseek-flash / qwen-vl-max)',
    prompt_tokens     int         default 0                 not null comment '输入 token（视觉为 input_tokens）',
    completion_tokens int         default 0                 not null comment '输出 token',
    total_tokens      int         default 0                 not null comment '总 token',
    create_time       datetime    default CURRENT_TIMESTAMP not null comment '调用时间'
)
    comment '模型token消耗明细表（每次大模型调用一行）';

create index idx_create_time
    on t_token_usage (create_time);

create index idx_practice
    on t_token_usage (practice_id);

create index idx_stage
    on t_token_usage (stage);

create table t_user
(
    id              bigint auto_increment comment '用户ID'
        primary key,
    user_no         varchar(32)                          null comment '用户编号',
    user_name       varchar(255)                         not null comment '用户名',
    password        varchar(255)                         not null comment '密码',
    phone           varchar(32)                          null comment '手机号',
    email           varchar(100)                         null comment '邮箱',
    id_card         varchar(64)                          null comment '身份证号',
    address         varchar(255)                         null comment '家庭住址',
    grade           varchar(32)                          null comment '年级',
    gender          tinyint    default 0                 null comment '性别 0未知 1男 2女',
    birthday        date                                 null comment '生日',
    status          tinyint    default 1                 null comment '状态 0禁用 1正常',
    user_type       varchar(50)                          null comment '用户类型:1学生 2家长 3老师 4机构管理员 5超级管理员 6销售',
    tenant_id       bigint                               null comment '所属机构ID',
    last_login_time datetime                             null comment '最后登录时间',
    last_login_ip   varchar(64)                          null comment '最后登录IP',
    login_count     int        default 0                 null comment '登录次数',
    remark          varchar(500)                         null comment '备注',
    deleted         tinyint(1) default 0                 null comment '逻辑删除',
    create_by       bigint                               null comment '创建人',
    create_time     datetime   default CURRENT_TIMESTAMP null,
    update_by       bigint                               null comment '更新人',
    update_time     datetime   default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP,
    column_name     int                                  null,
    column_name_2   int                                  null,
    column_name_3   int                                  null,
    column_name_4   int                                  null,
    column_name_5   int                                  null,
    role            varchar(20)                          null comment '角色：ADMIN/TEACHER/STUDENT/PARENT',
    constraint phone
        unique (phone),
    constraint user_no
        unique (user_no),
    constraint username
        unique (user_name)
)
    comment '用户基础表';

create index idx_org_id
    on t_user (tenant_id);

create index idx_phone
    on t_user (phone);

create index idx_user_type
    on t_user (user_type);

create table t_user_role
(
    id      bigint auto_increment
        primary key,
    user_id bigint not null comment '用户ID',
    role_id bigint not null comment '角色ID',
    constraint uk_user_role
        unique (user_id, role_id)
)
    comment '用户角色关联表';

create table users
(
    id        int auto_increment
        primary key,
    username  varchar(50)  null,
    password  varchar(255) null,
    role      varchar(50)  null,
    agency_id int          null,
    constraint username
        unique (username)
);

create index ix_users_id
    on users (id);
