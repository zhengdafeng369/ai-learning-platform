package com.ai.learning.generator;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.generator.FastAutoGenerator;
import com.baomidou.mybatisplus.generator.config.OutputFile;
import com.baomidou.mybatisplus.generator.config.rules.DateType;
import com.baomidou.mybatisplus.generator.fill.Column;
import com.baomidou.mybatisplus.generator.engine.FreemarkerTemplateEngine;

import java.util.Collections;

/**
 * MyBatis-Plus 代码生成器（开发期工具，不参与运行时）。
 *
 * <p>用法：修改下面的 {@code moduleName} 与 {@code tableNames} 后直接运行 {@link #main(String[])}，
 * 会在同包下生成 entity / mapper / service / controller 等骨架。注释里的其他模块与表名是保留的
 * 切换模板，不是历史死代码，不要批量删除。</p>
 *
 * <p>注意：生成结果只包含字段映射骨架，业务校验（租户隔离、年级归一、软删除条件）必须手工补，
 * 不要把生成代码直接用于生产接口。</p>
 */
public class CodeGenerator {

    public static void main(String[] args) {

        // 模块名
        String moduleName = "practice";
//        String moduleName = "question";
//        String moduleName = "learningFeedback";
//        String moduleName = "exercisePaper";
//        String moduleName = "knowledgeMastery";
//        String moduleName = "examResult";
//        String moduleName = "studentAnswer";
//        String moduleName = "studentUpload";
//        String moduleName = "knowledgePoint";
//        String moduleName = "examActivity";

        // 表名
        String tableNames = "t_practice";
//        String tableNames = "t_question";
//        String tableNames = "t_learning_feedback";
//        String tableNames = "t_exercise_paper";
//        String tableNames = "t_knowledge_mastery";
//        String tableNames = "t_exam_result";
//        String tableNames = "t_student_answer";
//        String tableNames = "t_student_upload";
//        String tableNames = "t_knowledge_point";
//        String tableNames = "t_exam_activity";



        // 项目路径
        String projectPath = System.getProperty("user.dir");
        try{
            FastAutoGenerator.create(
                            "jdbc:mysql://localhost:3306/ai_learning" +
                                    "?useUnicode=true" +
                                    "&characterEncoding=UTF-8" +
                                    "&serverTimezone=Asia/Shanghai",
                            "root",
                            "root"
                    )
                    /*
                     * 全局配置
                     */
                    .globalConfig(builder -> {
                        builder.author("ph")
                                // 覆盖文件
//                            .fileOverride()
                                // 禁止打开输出目录
                                .disableOpenDir()
                                // swagger
                                .enableSwagger()
                                // 时间类型
                                .dateType(DateType.TIME_PACK)
                                // 输出目录
                                .outputDir(projectPath + "/src/main/java");
                    })
                    /*
                     * 包配置
                     */
                    .packageConfig(builder -> {
                        builder.parent("com.ai.learning.modules")
                                .moduleName(moduleName)
                                // mapper.xml位置
                                .pathInfo(Collections.singletonMap(
                                        OutputFile.xml,
                                        projectPath + "/src/main/resources/mapper/" + moduleName
                                ));
                    })
                    /*
                     * 策略配置
                     */
                    .strategyConfig(builder -> {
                        builder.addInclude(tableNames)
                                // 表前缀
                                .addTablePrefix("t_");

                        /*
                         * Entity
                         */
                        builder.entityBuilder()
                                // lombok
                                .enableLombok()
                                // 字段注解
                                .enableTableFieldAnnotation()
                                // 文件覆盖
                                .enableFileOverride()
                                // 逻辑删除
                                .logicDeleteColumnName("deleted")
                                // 自动填充
                                .addTableFills(
                                        new Column("create_time", FieldFill.INSERT),
                                        new Column("update_time", FieldFill.INSERT_UPDATE)
                                );

                        /*
                         * Mapper
                         */
                        builder.mapperBuilder()
                                // Mapper注解
                                .enableMapperAnnotation()

                                // BaseResultMap
                                .enableBaseResultMap()

                                // BaseColumnList
                                .enableBaseColumnList()

                                // 覆盖
                                .enableFileOverride();

                        /*
                         * Service
                         */
                        builder.serviceBuilder()
                                .formatServiceFileName("%sService")
                                .formatServiceImplFileName("%sServiceImpl")
                                .enableFileOverride();

                        /*
                         * Controller
                         */
                        builder.controllerBuilder()
                                .enableRestStyle()
                                .enableFileOverride();
                    })
                    /*
                     * 模板配置
                     */
                    .templateConfig(builder -> {
                        builder.entity("/templates/entity.java")
                                .mapper("/templates/mapper.java")
                                .service("/templates/service.java")
                                .serviceImpl("/templates/serviceImpl.java")
                                .controller("/templates/controller.java")
                                .xml("/templates/mapper.xml");
                    })
                    /*
                     * 自定义文件
                     * 注意：customFile 方法需要传入一个 CustomFile 对象
                     */
                    .injectionConfig(builder -> {
                        // 使用 customFile 方法添加自定义文件
                        builder.customFile(customFileBuilder -> {
                            customFileBuilder.fileName("DTO.java")
                                    .templatePath("/templates/dto.java.ftl")
                                    .packageName("dto")
                                    .enableFileOverride();
                        });
                        // 可以继续添加其他自定义文件
                        builder.customFile(customFileBuilder -> {
                            customFileBuilder.fileName("VO.java")
                                    .templatePath("/templates/vo.java.ftl")
                                    .packageName("vo")
                                    .enableFileOverride();
                        });
                        builder.customFile(customFileBuilder -> {
                            customFileBuilder.fileName("Query.java")
                                    .templatePath("/templates/query.java.ftl")
                                    .packageName("query")
                                    .enableFileOverride();
                        });
                        builder.customFile(customFileBuilder -> {
                            customFileBuilder.fileName("Convert.java")
                                    .templatePath("/templates/convert.java.ftl")
                                    .packageName("convert")
                                    .enableFileOverride();
                        });
                    })
                    /*
                     * freemarker引擎
                     */
                    .templateEngine(new FreemarkerTemplateEngine())
                    /*
                     * 执行
                     */
                    .execute();
            System.out.println("✅ 代码生成成功！");
        } catch (Exception e) {
            System.err.println("❌ 代码生成失败，请查看下方错误信息：");
            e.printStackTrace(); // 打印详细错误堆栈
        }
    }
}