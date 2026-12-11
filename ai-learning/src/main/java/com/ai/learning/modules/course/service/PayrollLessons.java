package com.ai.learning.modules.course.service;

final class PayrollLessons {
    private PayrollLessons() {}

    // One entry per completed lesson. Old records can lack an actual start date.
    static final String COMPLETED_UNPAID = """
            SELECT s.tenant_id, s.teacher_id, s.id AS schedule_id, s.course_name, s.plan_date,
                   COALESCE(MIN(DATE(r.actual_start_time)), MIN(r.course_date), s.plan_date) AS course_date,
                   COALESCE(MAX(r.hourly_rate), s.hourly_rate, 0) AS rate
            FROM t_course_schedule s
            JOIN t_user u ON u.id = s.teacher_id AND u.tenant_id = s.tenant_id AND u.role = 'TEACHER'
            LEFT JOIN t_class_record r ON r.schedule_id = s.id AND r.tenant_id = s.tenant_id
                AND r.teacher_id = s.teacher_id AND r.status = 2 AND r.deleted = 0
            LEFT JOIN t_teacher_range_settlement_lesson paid ON paid.tenant_id = s.tenant_id
                AND paid.teacher_id = s.teacher_id AND paid.schedule_id = s.id
            LEFT JOIN t_teacher_settlement_lesson legacy_lesson ON legacy_lesson.tenant_id = s.tenant_id
                AND legacy_lesson.teacher_id = s.teacher_id AND legacy_lesson.schedule_id = s.id
            LEFT JOIN t_teacher_monthly_settlement legacy_month ON legacy_month.tenant_id = s.tenant_id
                AND legacy_month.teacher_id = s.teacher_id
                AND s.plan_date >= legacy_month.month_start AND s.plan_date < legacy_month.month_start + INTERVAL 1 MONTH
                AND legacy_month.course_count > 0
                AND NOT EXISTS (SELECT 1 FROM t_teacher_settlement_lesson item
                    WHERE item.tenant_id = legacy_month.tenant_id AND item.teacher_id = legacy_month.teacher_id
                      AND item.month_start = legacy_month.month_start)
            WHERE s.status = 4 AND s.deleted = 0 AND paid.schedule_id IS NULL
                AND legacy_lesson.schedule_id IS NULL AND legacy_month.teacher_id IS NULL
            GROUP BY s.tenant_id, s.teacher_id, s.id, s.course_name, s.plan_date, s.hourly_rate
            """;
}
