# AI Learning 项目日志管理使用规范

## 📋 目录
- [日志管理概述](#日志管理概述)
- [日志架构体系](#日志架构体系)
- [日志级别使用规范](#日志级别使用规范)
- [日志记录最佳实践](#日志记录最佳实践)
- [特殊日志类型](#特殊日志类型)
- [日志格式规范](#日志格式规范)
- [性能监控日志](#性能监控日志)
- [异常处理日志](#异常处理日志)
- [线上环境配置](#线上环境配置)
- [日志查询与分析](#日志查询与分析)

## 日志管理概述

### 技术栈
- **日志框架**: SLF4J + Logback
- **上下文管理**: MDC (Mapped Diagnostic Context)
- **请求追踪**: TraceId生成与传播
- **性能监控**: AOP切面 + MyBatis拦截器
- **异常处理**: 全局异常处理器

### 核心组件
1. **TraceContext** - 请求上下文管理，自动管理traceId、userId、tenantId
2. **LogHelper** - 统一日志工具类，提供丰富的日志方法
3. **RequestTraceFilter** - 请求追踪过滤器，自动生成traceId
4. **PerformanceMonitorAspect** - 性能监控切面，自动监控方法执行时间
5. **SlowQueryInterceptor** - 慢查询拦截器，记录执行时间超过阈值的SQL
6. **GlobalExceptionHandler** - 全局异常处理器，统一异常日志记录

## 日志架构体系

### 日志分层
```
Controller层 → Service层 → Mapper层
     ↓            ↓           ↓
  请求日志     业务日志    SQL日志
     ↓            ↓           ↓
  统一过滤器    性能监控    慢查询监控
     ↓            ↓           ↓
     请求上下文传播（TraceContext）
```

### 日志流程
```
用户请求 → RequestTraceFilter（生成traceId）→ Controller → Service → Mapper
    ↓                                              ↓
TraceContext设置上下文信息                    业务逻辑日志记录
    ↓                                              ↓
全局异常处理器记录异常                      性能监控记录执行时间
    ↓                                              ↓
统一日志格式输出到文件/控制台
```

## 日志级别使用规范

### TRACE（最详细）
**用途**: 极其详细的调试信息，仅用于开发调试

**使用场景**:
- 方法入口参数的详细信息
- 复杂算法的中间步骤
- 性能分析时的详细时间点

**示例**:
```java
log.trace("开始执行复杂算法，输入参数：{}", complexParam);
log.trace("算法第{}步完成，中间结果：{}", stepNumber, intermediateResult);
```

### DEBUG（调试信息）
**用途**: 调试信息，帮助开发人员理解系统运行状态

**使用场景**:
- 方法的进入和退出
- 重要的业务逻辑分支
- 条件判断的结果
- 数据处理的中间状态

**示例**:
```java
@Monitor(description = "用户数据查询", threshold = 500)
public User getUserById(Long userId) {
    log.debug("开始查询用户，userId={}", userId);
    
    User user = userMapper.selectById(userId);
    if (user == null) {
        log.debug("用户不存在，userId={}", userId);
    } else {
        log.debug("用户查询成功，userId={}, userName={}", userId, user.getUserName());
    }
    
    return user;
}
```

### INFO（重要信息）
**用途**: 系统正常运行的重要信息，用于问题排查和审计

**使用场景**:
- 系统启动和关闭
- 关键业务操作的开始和完成
- 重要状态变更
- 定时任务执行情况
- 第三方服务调用结果

**示例**:
```java
// 用户登录
LogHelper.info("[用户登录] 用户登录成功，userName={}, userId={}, 租户Id={}",
    userName, userId, tenantId);

// 数据变更
LogHelper.info("[数据删除] 删除用户，userId={}, 操作人={}", userId, operatorId);

// 定时任务
LogHelper.info("[定时任务] 开始执行学生作业批改，待批改数量={}", pendingCount);
```

### WARN（警告信息）
**用途**: 潜在问题，不影响系统运行但需要注意

**使用场景**:
- 业务异常（非系统错误）
- 降级处理
- 资源使用接近阈值
- 非预期的但可处理的输入
- 配置不合理但可以运行

**示例**:
```java
// 业务异常
LogHelper.warn("[业务异常] 学生班级不存在，studentId={}, classId={}", studentId, classId);

// 降级处理
LogHelper.warn("[降级处理] Redis连接失败，降级到数据库查询，key={}", cacheKey);

// 资源警告
LogHelper.warn("[资源警告] 线程池使用率过高，当前={}, 阈值={}", 
    currentUsage, threshold);

// 慢操作警告
LogHelper.warn("[慢操作] 外部API调用超时，api={}, 耗时={}ms", apiUrl, duration);
```

### ERROR（错误信息）
**用途**: 系统错误，影响功能但系统可以继续运行

**使用场景**:
- 系统异常（非业务异常）
- 数据库操作失败
- 文件操作失败
- 网络连接失败
- 不可恢复的配置错误

**示例**:
```java
// 系统异常
try {
    uploadFile(file);
} catch (IOException e) {
    LogHelper.error("[文件上传] 文件上传失败，fileName={}", fileName, e);
    throw new BusinessException("文件上传失败");
}

// 数据库异常
try {
    userMapper.insert(user);
} catch (Exception e) {
    LogHelper.error("[数据库操作] 用户创建失败，userName={}", userName, e);
    throw new BusinessException("用户创建失败");
}
```

## 日志记录最佳实践

### 1. 使用结构化日志格式
**推荐**: 使用方括号标识操作类型
```java
// 推荐
LogHelper.info("[用户注册] 用户注册成功，userName={}, userId={}", userName, userId);
LogHelper.info("[班级创建] 班级创建成功，className={}, studentCount={}", className, studentCount);
LogHelper.info("[作业提交] 学生提交作业，studentId={}, homeworkId={}", studentId, homeworkId);

// 不推荐
LogHelper.info("用户注册成功，用户名是{}，ID是{}", userName, userId);
log.info("班级创建成功，名称{}，学生数{}", className, studentCount);
```

### 2. 包含关键业务信息
**推荐**: 日志中包含足以定位问题的关键信息
```java
// 推荐 - 包含完整的业务上下文
LogHelper.info("[考试批改] 开始批改考试，examActivityId={}, studentCode={}, questionCount={}",
    examActivityId, studentCode, questionCount);

// 不推荐 - 缺少关键信息
log.info("开始批改考试");  // 无法知道是哪个考试、哪个学生
```

### 3. 避免敏感信息泄露
**推荐**: 对敏感信息进行脱敏处理
```java
// 推荐
String maskedPhone = phone.replaceAll("(\\d{3})\\d{4}(\\d{4})", "$1****$2");
LogHelper.info("[用户登录] 用户登录成功，userName={}, phone={}", userName, maskedPhone);

// 不推荐
log.info("用户登录成功，用户名={}，电话号码={}", userName, phone);  // 泄露手机号
```

### 4. 合理使用日志级别
**推荐**: 根据重要程度选择合适的日志级别
```java
// 推荐
LogHelper.debug("[方法执行] 开始查询用户数据，userId={}", userId);
LogHelper.info("[用户创建] 用户创建成功，userName={}, userId={}", userName, userId);
LogHelper.warn("[业务异常] 用户名已存在，userName={}", userName);
LogHelper.error("[系统异常] 数据库连接失败", e);

// 不推荐
log.debug("[用户创建] 用户创建成功");  // 重要操作应该用INFO
log.info("[方法执行] 开始查询数据");  // 调试信息应该用DEBUG
```

### 5. 记录关键操作的开始和结束
**推荐**: 对关键操作记录完整生命周期
```java
@Override
public void createClass(ClassCreateDTO dto) {
    LogHelper.info("[班级创建] 开始创建班级，className={}, studentCount={}", 
        dto.getClassName(), dto.getStudentIds() != null ? dto.getStudentIds().size() : 0);
    
    try {
        // 业务逻辑
        StudentClass studentClass = createStudentClass(dto);
        assignStudents(dto.getStudentIds(), studentClass.getId());
        
        LogHelper.info("[班级创建] 班级创建成功，classId={}, className={}, actualStudentCount={}", 
            studentClass.getId(), studentClass.getClassName(), studentClass.getCurrentStudentCount());
    } catch (Exception e) {
        LogHelper.error("[班级创建] 班级创建失败，className={}", dto.getClassName(), e);
        throw e;
    }
}
```

### 6. 使用LogHelper统一日志方法
**推荐**: 使用LogHelper提供的统一方法，自动包含上下文信息
```java
// 推荐 - 使用LogHelper
LogHelper.info("[用户登录] 用户登录成功，userName={}", userName);
LogHelper.audit("用户删除", "[用户删除] 删除用户，userId={}", userId);
LogHelper.external("阿里云OCR", "调用OCR接口，文件名={}", fileName);
LogHelper.slow("[慢查询] 用户列表查询耗时：{}ms", duration);

// 不推荐 - 直接使用log
log.info("用户登录成功，userName={}", userName);
```

## 特殊日志类型

### 1. 审计日志（Audit Log）
**用途**: 记录关键业务操作，用于安全审计和合规要求

**使用场景**:
- 用户权限变更
- 敏感数据删除
- 重要配置修改
- 财务相关操作

**示例**:
```java
@AuditLog(operation = "USER_DELETE", description = "删除用户")
public void deleteUser(Long userId) {
    LogHelper.audit("用户删除", "[用户删除] 开始删除用户，userId={}, 操作人={}", 
        userId, getCurrentUserId());
    
    // 业务逻辑
    
    LogHelper.audit("用户删除", "[用户删除] 用户删除成功，userId={}", userId);
}
```

### 2. 外部API调用日志
**用途**: 记录第三方服务调用情况，便于排查集成问题

**使用场景**:
- 支付接口调用
- 短信/邮件发送
- AI服务调用
- 第三方数据同步

**示例**:
```java
public void sendSms(String phone, String content) {
    long startTime = System.currentTimeMillis();
    
    try {
        LogHelper.external("短信服务", "开始发送短信，phone={}", maskPhone(phone));
        
        smsService.send(phone, content);
        
        long duration = System.currentTimeMillis() - startTime;
        LogHelper.external("短信服务", "短信发送成功，phone={}, 耗时={}ms", 
            maskPhone(phone), duration);
        
    } catch (Exception e) {
        long duration = System.currentTimeMillis() - startTime;
        LogHelper.error("[外部调用] 短信发送失败，phone={}, 耗时={}ms", 
            maskPhone(phone), duration, e);
        throw e;
    }
}
```

### 3. 性能日志
**用途**: 监控系统性能，发现性能瓶颈

**示例**:
```java
@Monitor(threshold = 1000, description = "用户数据查询")
public List<User> getUserList(QueryCondition condition) {
    // 业务逻辑
}

// 手动记录性能
public List<User> getUserListManual(QueryCondition condition) {
    long startTime = System.currentTimeMillis();
    
    try {
        List<User> users = userMapper.selectList(condition);
        
        long duration = System.currentTimeMillis() - startTime;
        LogHelper.performance("用户列表查询", duration, 1000);
        
        return users;
    } catch (Exception e) {
        long duration = System.currentTimeMillis() - startTime;
        LogHelper.error("[性能监控] 用户列表查询失败，耗时={}ms", duration, e);
        throw e;
    }
}
```

### 4. 慢操作日志
**用途**: 记录执行时间超过阈值的操作

**示例**:
```java
public void processLargeData() {
    long startTime = System.currentTimeMillis();
    
    try {
        // 复杂业务逻辑
        
        long duration = System.currentTimeMillis() - startTime;
        if (duration > 5000) {
            LogHelper.slow("[大数据处理] 数据处理耗时：{}ms，超过阈值5000ms", duration);
        }
        
    } catch (Exception e) {
        long duration = System.currentTimeMillis() - startTime;
        LogHelper.error("[大数据处理] 数据处理失败，耗时={}ms", duration, e);
        throw e;
    }
}
```

## 日志格式规范

### 控制台日志格式
```
2024-07-02 15:30:45.123 INFO  [http-nio-8080-exec-1] c.a.l.m.a.service.AuthServiceImpl - abc123def456 1001 2001 - [用户登录] 用户登录成功，userName=testUser
```

**格式说明**:
- `2024-07-02 15:30:45.123` - 时间戳（毫秒精度）
- `INFO` - 日志级别（带颜色）
- `[http-nio-8080-exec-1]` - 线程名称
- `c.a.l.m.a.service.AuthServiceImpl` - 类名（缩写）
- `abc123def456` - traceId
- `1001` - userId
- `2001` - tenantId
- `[用户登录] 用户登录成功，userName=testUser` - 日志内容

### 文件日志格式
```
2024-07-02 15:30:45.123 INFO [http-nio-8080-exec-1] com.ai.learning.modules.auth.service.AuthServiceImpl - traceId=abc123def456, userId=1001, tenantId=2001 - [用户登录] 用户登录成功，userName=testUser
```

**格式说明**: 与控制台格式相同，但不包含颜色代码

## 性能监控日志

### 自动性能监控
**Service层**: 自动监控所有Service方法，阈值2秒
**Controller层**: 自动监控所有Controller方法，阈值1秒

**示例输出**:
```
2024-07-02 15:30:45.123 WARN [http-nio-8080-exec-1] com.ai.learning.framework.aspect.PerformanceMonitorAspect - abc123def456 1001 2001 - [SLOW] [性能监控] Service层慢方法：UserServiceImpl.getAllUsers, 耗时：2345ms, 阈值：2000ms
```

### 自定义性能监控
**@Monitor注解**: 为特定方法设置自定义监控参数

```java
@Monitor(threshold = 500, description = "用户数据查询", logParams = true, logResult = false)
public User getUserById(Long userId) {
    // 业务逻辑
}
```

**注解参数**:
- `threshold` - 超时阈值（毫秒），默认1000ms
- `description` - 方法描述
- `logParams` - 是否记录参数，默认true
- `logResult` - 是否记录返回值，默认false

### 慢查询监控
**MyBatis拦截器**: 自动监控SQL执行时间，阈值2秒

**示例输出**:
```
2024-07-02 15:30:45.123 WARN [http-nio-8080-exec-1] com.ai.learning.framework.interceptor.SlowQueryInterceptor - abc123def456 1001 2001 - [慢查询] 2024-07-02 15:30:45.123 traceId=abc123def456, sqlId=UserMapper.selectAllUsers, 耗时=3456ms, 阈值=2000ms, SQL=SELECT * FROM t_user WHERE status = 1
```

## 异常处理日志

### 全局异常处理
**自动记录**: 所有异常都会被GlobalExceptionHandler自动记录

**异常类型**:
1. **BusinessException** - 业务异常，WARN级别
2. **ValidationException** - 参数校验异常，WARN级别
3. **RuntimeException** - 运行时异常，ERROR级别
4. **Exception** - 系统异常，ERROR级别

**示例输出**:
```
2024-07-02 15:30:45.123 WARN [http-nio-8080-exec-1] com.ai.learning.framework.exception.GlobalExceptionHandler - abc123def456 1001 2001 - [业务异常] uri=/api/user/1001, traceId=abc123def456, error=用户不存在
```

### 手动异常日志
**推荐**: 在业务逻辑中手动记录异常上下文

```java
public void updateUser(User user) {
    try {
        User existingUser = userMapper.selectById(user.getId());
        if (existingUser == null) {
            LogHelper.warn("[用户更新] 用户不存在，userId={}", user.getId());
            throw new BusinessException("用户不存在");
        }
        
        userMapper.updateById(user);
        LogHelper.info("[用户更新] 用户更新成功，userId={}", user.getId());
        
    } catch (Exception e) {
        LogHelper.error("[用户更新] 用户更新失败，userId={}", user.getId(), e);
        throw e;
    }
}
```

## 线上环境配置

### 生产环境日志配置
**日志级别**:
- **Root**: WARN级别
- **应用代码**: INFO级别
- **Spring框架**: WARN级别
- **MyBatis**: WARN级别

**日志输出**:
- **控制台**: 不输出
- **文件**: 只输出WARN/ERROR/ALL级别
- **异步**: 全部使用异步日志

**滚动策略**:
- **INFO日志**: 30天保留，最大3GB
- **WARN日志**: 30天保留，最大2GB
- **ERROR日志**: 60天保留，最大5GB
- **ALL日志**: 15天保留，最大10GB

### 日志文件位置
**默认路径**: `./logs/`

**日志文件**:
- `ai-learning-info.log` - INFO级别日志
- `ai-learning-warn.log` - WARN级别日志
- `ai-learning-error.log` - ERROR级别日志
- `ai-learning-all.log` - 所有级别日志

**归档路径**: `./logs/archive/`

**归档命名**: `ai-learning-{level}-{date}.{index}.log`

### 配置示例
```yaml
# application-prod.yml
spring:
  profiles:
    active: prod

logging:
  file:
    path: /var/log/ai-learning  # 生产环境日志路径
  level:
    root: WARN
    com.ai.learning: INFO
    org.springframework: WARN
    com.baomidou.mybatisplus: WARN
```

## 日志查询与分析

### 按traceId查询
**用途**: 查询单个请求的完整日志链路

**命令示例**:
```bash
grep "traceId=abc123def456" /var/log/ai-learning/ai-learning-all.log
```

### 按用户查询
**用途**: 查询特定用户的所有操作日志

**命令示例**:
```bash
grep "userId=1001" /var/log/ai-learning/ai-learning-all.log | grep "INFO"
```

### 按租户查询
**用途**: 查询特定机构的所有操作日志

**命令示例**:
```bash
grep "tenantId=2001" /var/log/ai-learning/ai-learning-all.log
```

### 按操作类型查询
**用途**: 查询特定类型的操作

**命令示例**:
```bash
grep "\[用户登录\]" /var/log/ai-learning/ai-learning-all.log
grep "\[考试批改\]" /var/log/ai-learning/ai-learning-all.log
```

### 错误日志分析
**用途**: 统计和分析系统错误

**命令示例**:
```bash
# 统计错误数量
grep "ERROR" /var/log/ai-learning/ai-learning-error.log | wc -l

# 查找最频繁的错误
grep "ERROR" /var/log/ai-learning/ai-learning-error.log | awk '{print $NF}' | sort | uniq -c | sort -nr

# 查找特定时间的错误
grep "2024-07-02 15:3" /var/log/ai-learning/ai-learning-error.log
```

### 慢操作分析
**用途**: 分析系统性能瓶颈

**命令示例**:
```bash
# 查找慢请求
grep "\[慢请求\]" /var/log/ai-learning/ai-learning-all.log

# 查找慢查询
grep "\[慢查询\]" /var/log/ai-learning/ai-learning-all.log

# 查找慢方法
grep "\[性能监控\].*超时" /var/log/ai-learning/ai-learning-all.log
```

### 审计日志查询
**用途**: 安全审计和合规检查

**命令示例**:
```bash
# 查找用户删除操作
grep "\[用户删除\]" /var/log/ai-learning/ai-learning-all.log

# 查找权限变更操作
grep "\[权限变更\]" /var/log/ai-learning/ai-learning-all.log

# 查找特定时间段的审计日志
grep "2024-07-02" /var/log/ai-learning/ai-learning-all.log | grep -E "\[用户删除\]|\[权限变更\]|\[配置修改\]"
```

## 附录

### A. 日志管理组件说明

#### TraceContext
**功能**: 管理请求上下文信息
**主要方法**:
- `setTraceId()` - 设置请求追踪ID
- `setUserId()` - 设置用户ID
- `setTenantId()` - 设置租户ID
- `getContextInfo()` - 获取完整上下文信息
- `clear()` - 清除上下文信息

#### LogHelper
**功能**: 统一的日志工具类
**主要方法**:
- `info()` - 记录INFO级别日志
- `warn()` - 记录WARN级别日志
- `error()` - 记录ERROR级别日志
- `slow()` - 记录慢操作日志
- `audit()` - 记录审计日志
- `external()` - 记录外部API调用日志
- `performance()` - 记录性能日志

### B. 监控阈值建议

**默认阈值**:
- **Controller方法**: 1秒
- **Service方法**: 2秒
- **SQL查询**: 2秒
- **HTTP请求**: 3秒
- **文件上传**: 30秒
- **AI服务调用**: 120秒

**调整建议**:
- **高并发接口**: 500ms
- **复杂查询**: 5秒
- **大数据处理**: 30秒
- **外部API调用**: 10秒

### C. 日志保留策略

**开发环境**:
- 保留时间: 7天
- 总大小限制: 1GB

**测试环境**:
- 保留时间: 30天
- 总大小限制: 5GB

**生产环境**:
- 保留时间: 60天
- 总大小限制: 20GB

### D. 常见问题

**Q: 如何处理敏感信息？**
A: 使用脱敏方法处理敏感信息，如手机号、身份证号等。

**Q: 如何避免日志过多？**
A: 合理使用日志级别，开发环境使用DEBUG，生产环境使用INFO。

**Q: 如何优化日志性能？**
A: 使用异步日志，避免在循环中记录日志，合理使用条件日志。

**Q: 如何排查日志丢失问题？**
A: 检查磁盘空间，检查日志滚动策略，检查异步日志队列配置。

---

**版本**: v1.0  
**更新日期**: 2024-07-02  
**维护者**: AI Learning 开发团队

请求追踪的远端地址来自 Servlet 容器，应用不直接采信客户端的转发头。
