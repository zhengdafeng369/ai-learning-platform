# 日志管理系统使用示例

本文档提供AI Learning项目中日志管理系统的实际使用示例。

## 📖 快速开始

### 1. 基础日志记录

```java
@Slf4j
@Service
public class UserServiceImpl implements UserService {
    
    // 使用LogHelper统一日志方法
    public void createUser(UserDTO dto) {
        LogHelper.info("[用户创建] 开始创建用户，userName={}", dto.getUserName());
        
        try {
            User user = convertToUser(dto);
            userMapper.insert(user);
            
            LogHelper.info("[用户创建] 用户创建成功，userId={}, userName={}", 
                user.getId(), user.getUserName());
        } catch (Exception e) {
            LogHelper.error("[用户创建] 用户创建失败，userName={}", dto.getUserName(), e);
            throw new BusinessException("用户创建失败");
        }
    }
}
```

### 2. 使用@Monitor注解进行性能监控

```java
@Service
public class UserServiceImpl implements UserService {
    
    // 自动性能监控，超过1秒会记录警告
    @Monitor(threshold = 1000, description = "用户列表查询")
    public List<User> getUserList(QueryCondition condition) {
        // 业务逻辑
        return userMapper.selectList(condition);
    }
    
    // 自定义监控参数
    @Monitor(threshold = 500, description = "用户详情查询", 
             logParams = true, logResult = false)
    public User getUserDetail(Long userId) {
        // 业务逻辑
        return userMapper.selectById(userId);
    }
}
```

### 3. 审计日志记录

```java
@Service
public class UserServiceImpl implements UserService {
    
    // 关键操作的审计日志
    public void deleteUser(Long userId) {
        LogHelper.audit("用户删除", "[用户删除] 开始删除用户，userId={}, 操作人={}", 
            userId, SecurityContext.getCurrentUserId());
        
        User user = userMapper.selectById(userId);
        if (user == null) {
            LogHelper.warn("[用户删除] 用户不存在，userId={}", userId);
            throw new BusinessException("用户不存在");
        }
        
        userMapper.deleteById(userId);
        
        LogHelper.audit("用户删除", "[用户删除] 用户删除成功，userId={}, userName={}", 
            userId, user.getUserName());
    }
}
```

### 4. 外部API调用日志

```java
@Service
public class SmsServiceImpl implements SmsService {
    
    @Override
    public void sendSms(String phone, String content) {
        long startTime = System.currentTimeMillis();
        
        try {
            LogHelper.external("短信服务", "开始发送短信，phone={}", maskPhone(phone));
            
            // 调用短信接口
            boolean success = smsClient.send(phone, content);
            
            long duration = System.currentTimeMillis() - startTime;
            
            if (success) {
                LogHelper.external("短信服务", "短信发送成功，phone={}, 耗时={}ms", 
                    maskPhone(phone), duration);
            } else {
                LogHelper.warn("[外部调用] 短信发送失败，phone={}, 耗时={}ms", 
                    maskPhone(phone), duration);
            }
            
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.error("[外部调用] 短信发送异常，phone={}, 耗时={}ms", 
                maskPhone(phone), duration, e);
            throw new BusinessException("短信发送失败");
        }
    }
    
    private String maskPhone(String phone) {
        return phone.replaceAll("(\\d{3})\\d{4}(\\d{4})", "$1****$2");
    }
}
```

### 5. 复杂业务流程日志

```java
@Service
public class ExamServiceImpl implements ExamService {
    
    @Transactional(rollbackFor = Exception.class)
    public void submitExam(Long examId, Long studentId, List<Answer> answers) {
        long startTime = System.currentTimeMillis();
        
        try {
            // 1. 记录开始
            LogHelper.info("[考试提交] 开始提交考试，examId={}, studentId={}, 题目数量={}", 
                examId, studentId, answers.size());
            
            // 2. 验证考试状态
            Exam exam = examMapper.selectById(examId);
            if (exam == null) {
                LogHelper.warn("[考试提交] 考试不存在，examId={}", examId);
                throw new BusinessException("考试不存在");
            }
            
            if (!exam.isOpen()) {
                LogHelper.warn("[考试提交] 考试已关闭，examId={}, studentId={}", examId, studentId);
                throw new BusinessException("考试已关闭");
            }
            
            // 3. 检查是否已提交
            ExamResult existingResult = examResultMapper.selectOne(
                new LambdaQueryWrapper<ExamResult>()
                    .eq(ExamResult::getExamId, examId)
                    .eq(ExamResult::getStudentId, studentId)
            );
            
            if (existingResult != null) {
                LogHelper.warn("[考试提交] 学生已提交过考试，examId={}, studentId={}", 
                    examId, studentId);
                throw new BusinessException("已提交过考试");
            }
            
            // 4. 保存答案
            LogHelper.debug("[考试提交] 开始保存学生答案，examId={}, studentId={}", 
                examId, studentId);
            
            for (Answer answer : answers) {
                StudentAnswer studentAnswer = new StudentAnswer();
                studentAnswer.setExamId(examId);
                studentAnswer.setStudentId(studentId);
                studentAnswer.setQuestionId(answer.getQuestionId());
                studentAnswer.setAnswerContent(answer.getContent());
                studentAnswerMapper.insert(studentAnswer);
            }
            
            LogHelper.debug("[考试提交] 答案保存完成，examId={}, studentId={}, 答案数量={}", 
                examId, studentId, answers.size());
            
            // 5. 计算成绩
            LogHelper.info("[考试提交] 开始计算成绩，examId={}, studentId={}", examId, studentId);
            
            BigDecimal score = calculateScore(examId, studentId, answers);
            
            // 6. 保存考试结果
            ExamResult examResult = new ExamResult();
            examResult.setExamId(examId);
            examResult.setStudentId(studentId);
            examResult.setScore(score);
            examResult.setSubmitTime(LocalDateTime.now());
            examResultMapper.insert(examResult);
            
            long duration = System.currentTimeMillis() - startTime;
            
            LogHelper.info("[考试提交] 考试提交成功，examId={}, studentId={}, score={}, 耗时={}ms", 
                examId, studentId, score, duration);
            
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.error("[考试提交] 考试提交失败，examId={}, studentId={}, 耗时={}ms", 
                examId, studentId, duration, e);
            throw e;
        }
    }
}
```

### 6. 慢操作监控

```java
@Service
public class DataExportServiceImpl implements DataExportService {
    
    @Override
    public void exportStudentData(Long classId, OutputStream outputStream) {
        long startTime = System.currentTimeMillis();
        
        try {
            LogHelper.info("[数据导出] 开始导出学生数据，classId={}", classId);
            
            // 1. 查询班级学生
            List<Student> students = studentMapper.selectList(
                new LambdaQueryWrapper<Student>()
                    .eq(Student::getClassId, classId)
            );
            
            LogHelper.info("[数据导出] 查询到学生数量，classId={}, count={}", classId, students.size());
            
            // 2. 导出数据
            ExcelWriter writer = ExcelUtil.getWriter(outputStream);
            writer.write(students);
            writer.close();
            
            long duration = System.currentTimeMillis() - startTime;
            
            // 记录性能
            LogHelper.performance("学生数据导出", duration, 5000);
            
            LogHelper.info("[数据导出] 数据导出成功，classId={}, 学生数量={}, 耗时={}ms", 
                classId, students.size(), duration);
            
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.error("[数据导出] 数据导出失败，classId={}, 耗时={}ms", 
                classId, duration, e);
            throw e;
        }
    }
}
```

### 7. 缓存操作日志

```java
@Service
public class UserServiceImpl implements UserService {
    
    @Autowired
    private RedisTemplate<String, Object> redisTemplate;
    
    @Override
    public User getUserById(Long userId) {
        String cacheKey = "user:" + userId;
        
        // 尝试从缓存获取
        Object cachedUser = redisTemplate.opsForValue().get(cacheKey);
        if (cachedUser != null) {
            LogHelper.cache("HIT", cacheKey);
            return (User) cachedUser;
        }
        
        LogHelper.cache("MISS", cacheKey);
        
        // 从数据库查询
        User user = userMapper.selectById(userId);
        if (user != null) {
            // 写入缓存
            redisTemplate.opsForValue().set(cacheKey, user, 30, TimeUnit.MINUTES);
            LogHelper.cache("PUT", cacheKey);
        }
        
        return user;
    }
}
```

### 8. 条件日志记录

```java
@Service
public class UserServiceImpl implements UserService {
    
    @Override
    public void updateUser(User user) {
        // 只在开发环境记录详细信息
        if (isDevEnvironment()) {
            LogHelper.debug("[用户更新] 更新前用户信息：{}", user);
        }
        
        userMapper.updateById(user);
        
        // 记录关键字段变更
        if (isDevEnvironment()) {
            LogHelper.debug("[用户更新] 更新后用户信息：{}", user);
        }
        
        // 总是记录关键操作
        LogHelper.info("[用户更新] 用户更新成功，userId={}", user.getId());
    }
}
```

### 9. API请求响应日志

```java
@RestController
@RequestMapping("/api/user")
public class UserController {
    
    @GetMapping("/{userId}")
    public Result<User> getUser(@PathVariable Long userId) {
        long startTime = System.currentTimeMillis();
        
        try {
            LogHelper.apiRequest("GET", "/api/user/" + userId, userId);
            
            User user = userService.getUserById(userId);
            
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.apiResponse("GET", "/api/user/" + userId, duration, 200);
            
            return Result.success(user);
            
        } catch (BusinessException e) {
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.apiResponse("GET", "/api/user/" + userId, duration, 400);
            return Result.error(400, e.getMessage());
            
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.apiResponse("GET", "/api/user/" + userId, duration, 500);
            return Result.error(500, "系统错误");
        }
    }
}
```

### 10. 事务操作日志

```java
@Service
public class ClassServiceImpl implements ClassService {
    
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void createClassWithStudents(ClassCreateDTO dto) {
        long startTime = System.currentTimeMillis();
        
        try {
            LogHelper.info("[班级创建] 开始创建班级，className={}, 学生数量={}", 
                dto.getClassName(), 
                dto.getStudentIds() != null ? dto.getStudentIds().size() : 0);
            
            // 1. 创建班级
            StudentClass studentClass = new StudentClass();
            BeanUtil.copyProperties(dto, studentClass);
            studentClass.setTenantId(TenantContext.getTenantId());
            studentClassMapper.insert(studentClass);
            
            LogHelper.info("[班级创建] 班级创建成功，classId={}, className={}", 
                studentClass.getId(), studentClass.getClassName());
            
            // 2. 分配学生
            if (dto.getStudentIds() != null && !dto.getStudentIds().isEmpty()) {
                LogHelper.info("[班级创建] 开始分配学生，classId={}, 学生数量={}", 
                    studentClass.getId(), dto.getStudentIds().size());
                
                List<ClassUser> classUsers = dto.getStudentIds().stream()
                    .map(studentId -> {
                        ClassUser classUser = new ClassUser();
                        classUser.setClassId(studentClass.getId());
                        classUser.setUserId(studentId);
                        classUser.setUserType("STUDENT");
                        classUser.setRoleType("STUDENT");
                        classUser.setStatus(1);
                        classUser.setJoinTime(LocalDateTime.now());
                        classUser.setTenantId(TenantContext.getTenantId());
                        return classUser;
                    })
                    .collect(Collectors.toList());
                
                classUserMapper.insertBatch(classUsers);
                
                LogHelper.info("[班级创建] 学生分配完成，classId={}, 实际分配数量={}", 
                    studentClass.getId(), classUsers.size());
            }
            
            // 3. 生成排课计划
            if (dto.getWeekDays() != null && !dto.getWeekDays().isEmpty()) {
                LogHelper.info("[班级创建] 开始生成排课计划，classId={}, 排课数量={}", 
                    studentClass.getId(), dto.getWeekDays().size());
                
                generateSchedule(studentClass.getId(), dto);
                
                LogHelper.info("[班级创建] 排课计划生成完成，classId={}", studentClass.getId());
            }
            
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.info("[班级创建] 班级创建完成，classId={}, className={}, 学生数量={}, 排课数量={}, 耗时={}ms", 
                studentClass.getId(), 
                studentClass.getClassName(), 
                dto.getStudentIds() != null ? dto.getStudentIds().size() : 0,
                dto.getWeekDays() != null ? dto.getWeekDays().size() : 0,
                duration);
            
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            LogHelper.error("[班级创建] 班级创建失败，className={}, 耗时={}ms", 
                dto.getClassName(), duration, e);
            throw new BusinessException("班级创建失败");
        }
    }
}
```

## 🔍 实际效果示例

### 日志输出示例

#### 控制台输出
```
2024-07-02 15:30:45.123 INFO  [http-nio-8080-exec-1] c.a.l.m.a.controller.AuthController - abc123def456 1001 2001 - [请求开始] POST /api/auth/login, traceId=abc123def456, clientIp=192.168.1.100, userAgent=Mozilla/5.0

2024-07-02 15:30:45.234 INFO  [http-nio-8080-exec-1] c.a.l.m.a.service.AuthServiceImpl - abc123def456 1001 2001 - [用户登录] 用户登录成功，userName=testUser, userId=1001, tenantId=2001

2024-07-02 15:30:45.234 INFO  [http-nio-8080-exec-1] c.a.l.m.a.controller.AuthController - abc123def456 1001 2001 - [请求完成] POST /api/auth/login, traceId=abc123def456, status=200, duration=111ms
```

#### 文件输出
```
2024-07-02 15:30:45.123 INFO [http-nio-8080-exec-1] com.ai.learning.modules.auth.controller.AuthController - traceId=abc123def456, userId=1001, tenantId=2001 - [请求开始] POST /api/auth/login

2024-07-02 15:30:45.234 INFO [http-nio-8080-exec-1] com.ai.learning.modules.auth.service.AuthServiceImpl - traceId=abc123def456, userId=1001, tenantId=2001 - [用户登录] 用户登录成功，userName=testUser

2024-07-02 15:30:45.234 INFO [http-nio-8080-exec-1] com.ai.learning.modules.auth.controller.AuthController - traceId=abc123def456, userId=1001, tenantId=2001 - [请求完成] POST /api/auth/login, status=200, duration=111ms
```

#### 慢查询警告
```
2024-07-02 15:30:45.123 WARN [http-nio-8080-exec-1] com.ai.learning.framework.interceptor.SlowQueryInterceptor - traceId=abc123def456, userId=1001, tenantId=2001 - [慢查询] 2024-07-02 15:30:45.123 traceId=abc123def456, sqlId=UserMapper.selectAllUsers, 耗时=3456ms, 阈值=2000ms, SQL=SELECT * FROM t_user WHERE status = 1

2024-07-02 15:30:45.123 WARN [http-nio-8080-exec-1] com.ai.learning.framework.interceptor.SlowQueryInterceptor - [慢查询分析] 建议检查索引：UserMapper.selectAllUsers 可能在进行全表扫描
```

#### 性能监控警告
```
2024-07-02 15:30:45.123 WARN [http-nio-8080-exec-1] com.ai.learning.framework.aspect.PerformanceMonitorAspect - traceId=abc123def456, userId=1001, tenantId=2001 - [SLOW] [性能监控] Service层慢方法：UserServiceImpl.getAllUsers, 耗时=2345ms, 阈值：2000ms

2024-07-02 15:30:45.123 WARN [http-nio-8080-exec-1] com.ai.learning.framework.aspect.PerformanceMonitorAspect - [性能监控] 超时方法参数：QueryCondition(status=1, keyword=null)
```

#### 异常处理日志
```
2024-07-02 15:30:45.123 WARN [http-nio-8080-exec-1] com.ai.learning.framework.exception.GlobalExceptionHandler - traceId=abc123def456, userId=1001, tenantId=2001 - [业务异常] uri=/api/user/1001, traceId=abc123def456, error=用户不存在

2024-07-02 15:30:45.123 ERROR [http-nio-8080-exec-1] com.ai.learning.modules.auth.service.AuthServiceImpl - traceId=abc123def456, userId=1001, tenantId=2001 - [用户登录] 用户登录失败，userName=invalidUser, error=密码错误

com.ai.learning.framework.exception.BusinessException: 密码错误
    at com.ai.learning.modules.auth.service.impl.AuthServiceImpl.login(AuthServiceImpl.java:89)
    at com.ai.learning.modules.auth.controller.AuthController.login(AuthController.java:45)
    ...
```

## 📋 最佳实践总结

1. **使用统一的日志格式**: `[操作类型] 操作描述，关键参数`
2. **包含足够的上下文信息**: 确保日志能够独立定位问题
3. **合理使用日志级别**: DEBUG用于调试，INFO用于重要操作，WARN用于警告，ERROR用于错误
4. **保护敏感信息**: 对手机号、身份证号等敏感信息进行脱敏处理
5. **记录关键操作**: 记录操作的开始、完成、关键步骤和异常
6. **使用性能监控**: 为关键方法添加@Monitor注解
7. **利用TraceContext**: 自动包含traceId、userId、tenantId等上下文信息
8. **处理异常时记录完整信息**: 包含异常消息和堆栈信息

---

通过以上示例，你可以在实际开发中快速使用项目的日志管理系统，实现清晰、规范、便于查询的日志记录。