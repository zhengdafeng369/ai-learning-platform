package com.ai.learning.modules.practice.mapper;

import com.ai.learning.modules.practice.entity.ReportFollowup;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 家长报告回执 Mapper。
 *
 * <p>三个 upsert 都依赖表上 (student_id, period_key, subject) 的唯一键做 ON DUPLICATE KEY UPDATE，
 * 属于「写覆盖」语义：传参里未包含的列不会被清空，但 tenant_id、ip_hash、update_time 每次都会被刷新。
 * tenant_id 由入参显式写入而非依赖租户拦截器，调用方必须填好 row.tenantId，否则会写成空值。
 * 该表无逻辑删除列，也无租户拦截器兜底，所有按学生的查询需调用方自行确认学生归属。</p>
 */
@Mapper
public interface ReportFollowupMapper extends BaseMapper<ReportFollowup> {

    /**
     * 记录已读：首次插入按一天一次计数；同一自然日重复查看只刷新时间，不增加计数。
     * 先比较 view_date 再回写它，保证同一天的判断取到旧值。
     */
    @Insert("""
            INSERT INTO t_report_followup
                (id, tenant_id, student_id, period_key, subject, viewed_at, view_date, view_count, ip_hash, create_time, update_time)
            VALUES
                (#{id}, #{tenantId}, #{studentId}, #{periodKey}, #{subject}, #{viewedAt}, #{viewDate}, 1, #{ipHash}, #{createTime}, #{updateTime})
            ON DUPLICATE KEY UPDATE
                viewed_at = IF(view_date = VALUES(view_date), viewed_at, VALUES(viewed_at)),
                view_count = IF(view_date = VALUES(view_date), view_count, view_count + 1),
                view_date = VALUES(view_date),
                tenant_id = VALUES(tenant_id),
                ip_hash = VALUES(ip_hash),
                update_time = VALUES(update_time)
            """)
    int upsertView(ReportFollowup row);

    /** 覆盖写入家庭约定。 */
    @Insert("""
            INSERT INTO t_report_followup
                (id, tenant_id, student_id, period_key, subject, action_text, action_at, ip_hash, create_time, update_time)
            VALUES
                (#{id}, #{tenantId}, #{studentId}, #{periodKey}, #{subject}, #{actionText}, #{actionAt}, #{ipHash}, #{createTime}, #{updateTime})
            ON DUPLICATE KEY UPDATE
                action_text = VALUES(action_text),
                action_at = VALUES(action_at),
                tenant_id = VALUES(tenant_id),
                ip_hash = VALUES(ip_hash),
                update_time = VALUES(update_time)
            """)
    int upsertAction(ReportFollowup row);

    /** 覆盖写入回顾结论。 */
    @Insert("""
            INSERT INTO t_report_followup
                (id, tenant_id, student_id, period_key, subject, review_result, review_text, review_at, ip_hash, create_time, update_time)
            VALUES
                (#{id}, #{tenantId}, #{studentId}, #{periodKey}, #{subject}, #{reviewResult}, #{reviewText}, #{reviewAt}, #{ipHash}, #{createTime}, #{updateTime})
            ON DUPLICATE KEY UPDATE
                review_result = VALUES(review_result),
                review_text = VALUES(review_text),
                review_at = VALUES(review_at),
                tenant_id = VALUES(tenant_id),
                ip_hash = VALUES(ip_hash),
                update_time = VALUES(update_time)
            """)
    int upsertReview(ReportFollowup row);

    /**
     * 按唯一键精确取一行回执，用于组装「上一次约定/回顾」的对照数据。
     *
     * @param subject 学科筛选取值，全科用空串（不是 null），否则命中不了唯一键
     * @return 不存在的周期返回 null，调用方需判空
     */
    @Select("""
            SELECT * FROM t_report_followup
            WHERE student_id = #{studentId} AND period_key = #{periodKey} AND subject = #{subject}
            """)
    ReportFollowup selectByKey(@Param("studentId") Long studentId, @Param("periodKey") String periodKey,
                               @Param("subject") String subject);

    /** 该生近 N 条有内容的回执，周期起始日倒序。 */
    @Select("""
            <script>
            SELECT * FROM t_report_followup
            WHERE student_id = #{studentId}
              AND (viewed_at IS NOT NULL
                   OR (action_text IS NOT NULL AND action_text &lt;&gt; '')
                   OR (review_result IS NOT NULL AND review_result &lt;&gt; ''))
              <if test="subject != null and subject != ''">AND subject = #{subject}</if>
            ORDER BY period_key DESC, id DESC
            LIMIT #{limit}
            </script>
            """)
    List<ReportFollowup> listByStudent(@Param("studentId") Long studentId, @Param("subject") String subject,
                                       @Param("limit") int limit);
}
