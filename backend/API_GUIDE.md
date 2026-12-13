# API 使用指南

## 认证接口

### 1. 手机号登录

`POST /api/auth/login` 接收 `phone` 和 `password`。成功时返回令牌、用户 ID、显示姓名、角色和机构信息。

### 2. 注册和找回密码

- `POST /api/auth/register` 接收 `userName`（显示姓名）、`phone`（唯一登录手机号）、`smsCode`、`password`、`role` 和可选的 `inviteCode`。个人注册角色为 `INDEPENDENT_STUDENT` 或 `INDEPENDENT_TEACHER`。

- `POST /api/auth/sms/code` 接收 `phone` 和 `purpose`，用途为 `register`、`institution` 或 `reset`。
- `POST /api/auth/password-reset/sms` 接收 `phone`、`code` 和新 `password`。
- 已登录用户通过 `GET /api/user/login-phone` 查询验证状态，使用 `POST /api/user/login-phone/code` 和 `POST /api/user/login-phone` 发送和核验短信。提交手机号、当前密码及核验时的验证码。

手机号使用中国大陆 11 位号码，短信验证码为 6 位。个人注册和重置密码要求至少 12 个字符，UTF-8 编码不得超过 72 字节。

短信认证部署时先执行 `sql/add_sms_phone_verification.sql`。后端配置
`ALIYUN_SMS_ACCESS_KEY_ID`、`ALIYUN_SMS_ACCESS_KEY_SECRET`、`ALIYUN_SMS_SIGN_NAME`、
`ALIYUN_SMS_TEMPLATE_CODE`，可选 `ALIYUN_SMS_SCHEME_NAME`。模板须支持 `code` 和 `min` 参数。
授权仅需 `dypns:SendSmsVerifyCode` 和 `dypns:CheckSmsVerifyCode`。

启用机构邀请码前执行 `sql/add_student_referral.sql` 和 `sql/add_deep_student_invites.sql`。机构后台可以分享
`/login?invite=<邀请码>`，学生也可手填邀请码。`GET /api/auth/student-invite?code=...` 返回机构名称和合作模式。

深度合作邀请码会将新学生加入该机构租户，机构按现有学生月数流程开通权益。一般合作邀请码保存推荐关系，
首单按现有规则计算优惠与返点。机构切换合作模式时会更换邀请码。

### 3. 用户登出
**端点**: `POST /auth/logout`

**请求体**: 无需请求体

**响应**:
```json
{
  "code": 200,
  "message": "success",
  "data": "退出登录成功",
  "timestamp": 1686789012345
}
```

**说明**: 当前实现只返回成功信息，前端需在本地删除token

---

### 4. 重置密码
**端点**: `POST /auth/resetPassword/{userId}`

**路径参数**:
- `userId` - 用户ID (Long)

**查询参数**:
- `oldPassword` - 旧密码 (String)
- `newPassword` - 新密码 (String)

**示例请求**:
```
POST /auth/resetPassword/123?oldPassword=oldpass123&newPassword=newpass456
```

**响应 (成功)**:
```json
{
  "code": 200,
  "message": "success",
  "data": "密码重置成功",
  "timestamp": 1686789012345
}
```

**可能的错误**:
- `用户不存在` - 用户不存在
- `旧密码错误` - 旧密码不匹配
- `新密码不能与旧密码相同` - 新旧密码相同

---

### 5. 更新用户头像
**端点**: `POST /auth/updateAvatar/{userId}`

**路径参数**:
- `userId` - 用户ID (Long)

**查询参数**:
- `avatar` - 头像URL (String)

**示例请求**:
```
POST /auth/updateAvatar/123?avatar=https://example.com/avatar.jpg
```

**响应 (成功)**:
```json
{
  "code": 200,
  "message": "success",
  "data": "头像更新成功",
  "timestamp": 1686789012345
}
```

**可能的错误**:
- `用户不存在` - 用户不存在
- `头像URL不能为空` - 头像URL为空或仅包含空格

---

### 6. 更新用户信息（综合更新）
**端点**: `POST /auth/updateUserInfo/{userId}`

**路径参数**:
- `userId` - 用户ID (Long)

**请求体**:
```json
{
  "oldPassword": "oldpass123",
  "newPassword": "newpass456",
  "nickname": "John Doe",
  "avatar": "https://example.com/avatar.jpg",
  "phone": "13812345678"
}
```

**说明**:
- 如果 `oldPassword` 和 `newPassword` 不为空，则会更新密码
- `nickname`, `avatar`, `phone` 为可选字段，仅更新非空字段
- 所有字段都可选，但建议至少提供一个要更新的字段

**响应 (成功)**:
```json
{
  "code": 200,
  "message": "success",
  "data": "用户信息更新成功",
  "timestamp": 1686789012345
}
```

**可能的错误**:
- `用户不存在` - 用户不存在
- `旧密码错误` - 旧密码不匹配（如果提供了密码更新）
- `新密码不能与旧密码相同` - 新旧密码相同（如果提供了密码更新）

---

## 通用说明

### 认证方式
大部分接口需要进行身份验证（除了 `/login` 和 `/register`）：

**请求头**:
```
Authorization: Bearer {token}
```

或

```
token: {token}
```

**说明**: 登录后会返回一个JWT token，需要在后续请求中携带此token

### 响应格式
所有接口都遵循统一的响应格式：

```json
{
  "code": 200,              // HTTP状态码
  "message": "success",     // 提示信息
  "data": {...},            // 返回数据（可选）
  "timestamp": 1686789012345 // 时间戳
}
```

### 错误处理
- `code` 为 200 表示成功
- `code` 非 200 表示失败，具体错误信息在 `message` 字段

---

## 使用示例

### cURL 示例

**登录**:
```bash
curl -X POST http://localhost:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"phone":"13812345678","password":"example-password"}'
```

**注册**:
```bash
curl -X POST http://localhost:8080/api/auth/register \
  -H "Content-Type: application/json" \
  -d '{
    "userName":"示例姓名",
    "password":"example-password",
    "phone":"13812345678",
    "smsCode":"123456",
    "role":"INDEPENDENT_STUDENT",
    "grade":"初一",
    "gender":2,
    "birthday":"2012-09-01",
    "address":"示例地区"
  }'
```

**重置密码**:
```bash
curl -X POST "http://localhost:8099/auth/resetPassword/123?oldPassword=oldpass&newPassword=newpass" \
  -H "token: {your_token}"
```

**更新头像**:
```bash
curl -X POST "http://localhost:8099/auth/updateAvatar/123?avatar=https://example.com/avatar.jpg" \
  -H "token: {your_token}"
```

**更新用户信息**:
```bash
curl -X POST http://localhost:8099/auth/updateUserInfo/123 \
  -H "Content-Type: application/json" \
  -H "token: {your_token}" \
  -d '{
    "oldPassword":"oldpass123",
    "newPassword":"newpass456",
    "nickname":"John Doe",
    "avatar":"https://example.com/avatar.jpg",
    "phone":"13812345678"
  }'
```

---

## 数据库要求

确保MySQL数据库中有以下表：

```sql
CREATE TABLE user (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  username VARCHAR(255) NOT NULL UNIQUE,
  password VARCHAR(255) NOT NULL,
  phone VARCHAR(20),
  email VARCHAR(255),
  nickname VARCHAR(255),
  avatar VARCHAR(500),
  status INT DEFAULT 1,
  created_at DATETIME,
  updated_at DATETIME,
  last_login_time DATETIME
);
```

---

## 技术实现细节

### 密码安全
- 所有密码使用 **BCrypt** 加密存储
- 密码对比使用 `BCrypt.checkpw()` 进行安全比对

### 认证与授权
- JWT token 有效期：**30分钟**
- Token 存储在 **Redis** 中，键格式：`login:{token}`
- 每个请求都需要在请求头中提供有效的token

### 数据库操作
- 使用 **MyBatis** 框架进行数据库操作
- SQL语句通过注解方式定义 (@Select, @Insert, @Update)
- 自动转换下划线命名为驼峰命名 (created_at → createdAt)


## 登录页注册与找回密码

个人注册、机构注册和找回密码使用短信验证码。已有开发账号可在登录后补验手机号。
登录手机号尚未验证时无法通过自助找回密码。个人资料中的邮箱为联系信息。

登录和验证码限流使用请求的连接地址。生产环境使用反向代理时，应在可信入口做来源 IP
限流，或在容器中配置只接受可信代理的转发信息，并由入口覆盖客户端传入的转发头。

## 百度 OCR 与教师复核上线

### 数据库迁移

Java 管理后端和 Python OCR worker 必须连接同一个应用数据库。先执行下列 MySQL 迁移，再部署应用。先确认目标库已经应用常规练习、题库复用和 AI 用量迁移，包含 `sql/add_practice_reuse.sql`、`sql/add_ai_cost_accounting.sql` 与当前批改流程使用的历史变更。

1. `sql/add_ai_runtime_settings.sql` 创建平台运行配置。新环境默认使用百度 OCR。已有配置通过主键保留，上线前应核对是否为预期值。
2. `sql/add_practice_manual_grading.sql` 创建教师人工判分审计表。
3. `sql/add_practice_grading_source.sql` 创建新批改操作的来源表。历史记录不回填，也不会重跑试卷。

```sql
SELECT paper_provider, handwriting_provider, figure_mode, revision
FROM t_ai_runtime_settings WHERE id = 1;

SELECT practice_id, question_id, source_kind, paper_provider, handwriting_provider,
       figure_mode, settings_revision, details, created_at
FROM t_practice_grading_source
WHERE practice_id = ? ORDER BY id;
```

### 配置与发布

- 运行设置支持 `baidu` 和 `aliyun`。超级管理员使用 `POST /api/saas/ai-runtime/test/route_baidu` 或 `route_aliyun` 验证对应路线。切换需要十分钟内该路线的成功结果，单接口结果不能用于放行。旧分阶段字段保留兼容。
- 授权教师可以查看原图并人工判分。千问网页版复核结果作为草稿导入，提交时 `POST /api/practice/{practiceId}/manual-grading/{questionId}` 可附带 `webReview`。内容包括 `questionNo`、`stem`、`type`、`options`、`standardAnswer`、`solutionSteps`、`knowledgePoints` 和 `maximum`。
- 复核只处理当前练习尚待复核的题，服务端校验题号、题型、选项内容、答案字母和判分结果。确认后更新原题及作答，写入判分审计，符合条件的题进入本地检索索引。

### 来源标记

`t_practice_grading_source` 按事件追加记录。整卷保存 `full_ocr`，单题重跑保存 `question_rerun`，人工判分保存 `manual_review`，确认网页复核则保存 `qwen_web_review`。OCR 事件记录供应商、配置版本、接口实际调用计数、试卷缓存复用状态和可确认的逐题作答来源。组合图形模式是任务设置，实际调用以 `details.calls` 为准。人工事件记录判分人和作答记录 ID，原作答、复核依据和人工得分保存在 `t_practice_manual_grade`。

### OCR 接口测试与官网报价

在「系统管理 → AI 运行设置」逐项发送合成试卷测试。测试会调用供应商并可能消耗额度。报价来自供应商官网的公开按量价格，服务端缓存五分钟，页面显示获取时间。官网格式变化或无法访问时，页面显示上次可用价格或注明暂无可核实报价。

部署前在 Java 和 Python 两端配置相同的 `AI_RUNTIME_PROBE_TOKEN`。Java 的 `AI_RUNTIME_WORKER_URL` 默认是 `http://127.0.0.1:8000`，服务分开部署时设为 worker 内网地址。Python 启用了全局 API Key 鉴权时，Java 同时使用 `AI_RUNTIME_WORKER_API_KEY` 传递该鉴权。更新 Python 依赖后再部署。诊断和报价功能无需数据库迁移。

### 百度补漏与手写交叉核对

先应用 `sql/add_ocr_fallback_switches.sql` 再发布 Java、Python 和管理前端。两个选项默认关闭，阿里云默认供应商保持原配置。开启后使用现有百度应用凭证，并为应用授权高精度含位置版 `accurate` 和手写文字识别 `handwriting`。

补漏接口只增加当前切题遗漏的题号锚点，或核对已经补回的锚点。单靠首行补回的题保留待复核。专用手写只用于已有不确定信号的卷面作答，冲突时交给人工复核。整页匹配成功的选择题保持原有处理。各次调用和逐题核对结果可在 `t_practice_grading_source.details` 查询。

## 练习上传与重跑

下列路径使用 Java 服务地址和登录令牌。返回的练习 ID 可用于后续查询。

| 方法与路径 | 用途 |
| --- | --- |
| `POST /api/practice/upload` | 表单必填 `title`、`subject`、`paperFiles`，可选 `answerFiles`、`assignmentId`。试卷和答题卡不限张数 |
| `GET /api/practice/result/{practiceId}` | 查看练习结果。状态 0 为待处理、1 为处理中、2 为已完成、3 为失败。完成后仍需检查失败页和待核分数 |
| `POST /api/practice/{id}/rerun` | 请求体 `{}` 为整卷重跑，`{"questionId":456}` 为单题重跑。受理后以原练习 ID 查询进度 |
| `GET /api/practice/{practiceId}/questions/{questionId}/crop` | 读取有权限访问的题目切片 |
| `GET /api/practice/{practiceId}/original-images` | 按批改记录读取权限返回原图页 ID、类型及顺序，适用于各批改状态 |
| `GET /api/practice/{practiceId}/original-images/{imageId}` | 返回该记录中的单页图片二进制，越权、图片不属于该记录或文件缺失时返回 404 |
| `POST /api/practice/{practiceId}/manual-grading/{questionId}` | 授权人员提交逐题人工判分 |

整卷上传支持 JPG、PNG 和 BMP，单张最多 5 MB，单次请求默认最多 100 MB。试卷和答题卡不限张数。Java 在保存或预占额度前校验所有图片的实际格式、解码与尺寸（短边至少 160 像素，总像素不超过 3200 万）。旧记录仍可读取已保存的 WebP 原图。

上传单张图片默认上限 5 MB，整批请求默认上限 100 MB。超限返回 HTTP 413，提示说明超限范围和实际限制。

上传及重跑受理后由 Python worker 异步处理。重跑要求练习已完成或失败，并检查权限。单题重跑还需要题目关联到该练习并有切片信息。

```bash
curl -fsS http://127.0.0.1:8080/api/practice/upload \
  -H "Authorization: Bearer ${TOKEN}" \
  -F 'title=初中数学测试' \
  -F 'subject=JHighSchool_Math' \
  -F 'paperFiles=@sample-paper.jpg'
```

### 平台收费默认方案

以下接口仅供超级管理员操作。 `GET /api/billing/platform-defaults` 返回 `general`（已发布的首单 `discountPercent` 和 `rebatePercent`，未发布时为 null）及 `deepPrices`（按 50、200、500 学生月门槛顺序排列）。

`PUT /api/billing/platform-defaults/{audience}` 在同一事务保存 `policy` 和 `plans`。`INSTITUTION` 需同时提交 `general`。首单条件用于后续机构审核表单预填，审核人可调整，既有机构沿用已确认的合同条件。

`PUT /api/billing/platform-defaults/deep-prices` 接收三个元／学生月价格组成的数组。仅保存待启用草稿，采购和学生开通流程仍读取原有合作条款。

收费标准页使用 `PUT /api/billing/configuration/{audience}` 提交同一个 `policy`、`plans` 及可选 `general` 请求，在一个事务内发布。权限与原收费规则及套餐接口一致，机构管理员应用于本机构，只有超级管理员可发布额度及一般合作默认条款。收费标准页读取现行配置，载入推荐值仅修改页面草稿。

个人注册可提交选填 `email`、`idCard`、`gender`（0 未知、1 男、2 女）、`birthday`（YYYY-MM-DD）和 `address`。学生可选填 `grade`（一年级至六年级、初一至初三、高一至高三），独立教师必填九科之一的 `subject`。提供身份证号时，校验出生日期和性别是否一致，缺失项可由有效证件信息补齐。新增账号的密码统一至少 12 个字符且最多 72 个 UTF-8 字节。既有账号仍使用原密码登录。机构合作注册以申请的管理员姓名初始化联系人。

学生充值页接口返回 `institutionName`（实际机构归属）和 `canBindInvite`（能否补绑一般合作推荐）。`POST /api/billing/recharge/mine/bind-invite` 接受 `inviteCode`。独立学生可在无缴费及待审核订单、且未绑定时补绑一次。绑定不变更租户。

独立教师用 `GET/POST /api/independent-teacher-invites/roster` 查看名册、生成或更换邀请码。独立学生通过 `POST /preview` 核对教师，再以同一码和 `teacherId` 调用 `POST /join`；`GET /teachers` 查看已加入的教师。邀请名册与机构归属、历史学情读取权限相互独立。

`GET /api/user/info` 对机构成员返回当前机构名称 `tenantName`。教师批量创建使用 `POST /api/teacher/import`，请求为 `{tenantId, teachers}`，每行采用新增教师 DTO。平台管理员需选目标机构，机构管理员由服务端限定为本机构。每次 1 至 100 行，任一行失败整批回滚。

`POST /api/student/import` 批量创建学生，接收新增学生 DTO 数组，每次 1 至 100 行。平台管理员须为每行指定同一个所属机构，机构管理员的账号归属由当前会话限定。接口复用单个学生创建规则，任何一行失败则整批回滚，并返回对应的 CSV 行号。

超级管理员使用 `POST /api/saas/tenant/import` 批量新增机构。请求为 `{packageId, institutions}`，每行沿用单个机构新增字段，容量规格由批次指定。最多 100 家，任一行失败则回滚该批全部机构和管理员。机构创建后可在机构管理中确认合作模式。

从试卷收藏同一练习中的同一题时，重复提交返回已有收藏 ID。此规则适用于保存时已记录来源题目 ID 的收藏。编辑个人收藏保留其来源标识。`DELETE /api/practice/question-bank/{id}` 删除当前教师的个人收藏，原试卷和已经分配的练习仍可使用。收藏不存在或归属其他账号时返回业务错误。

`POST /api/practice/question-bank/recognize-many` 接收一张 `photo` 和 `subject`，返回按版面顺序排列的试题数组。前端确认后按图片分别调用，保留各图结果。 `POST /api/practice/question-bank/photo-selection` 接收所选拍照题的收藏请求数组并在一个事务内保存。整卷批改仍走试卷上传接口。

超级管理员使用 `GET /api/saas/ai-runtime/probes` 查询各识别接口最近一次测试图结果。`POST /api/saas/ai-runtime/test/{operation}` 持久化结果，并允许 `dashscope_vision` 验证百炼单项接口。失败记录包含安全的原因，诊断链路异常会通知超级管理员。

`GET /api/practice/records` 支持可选 `recordId` 精确筛选，仍按现有用户及机构权限过滤。成本页使用它定位失败试卷。

### 注册来源

学生、教师、用户和机构的管理查询可返回 `registrationSource`。取值为 `LOGIN_PAGE`（登录页个人注册）、`INSTITUTION_APPLICATION`（公开机构申请，经审核开通）、`INSTITUTION_CREATED`（机构管理员创建或导入）和 `PLATFORM_CREATED`（超级管理员开通）。历史记录未核实时为空。来源由创建请求的服务端入口确定，后续归属变化不覆盖来源。部署前执行 `sql/add_registration_source.sql`。


### 识别不准确反馈

`POST /api/practice/{practiceId}/question/{questionId}/recognition-feedback` 请求体为 `{"version":1}`。只允许可管理该练习的用户提交。批改结果逐题返回 `recognitionAvailable`、`recognitionVersion`、`recognitionAttempts`、`recognitionPending` 和 `recognitionOutcome`。同版本或尚在处理的请求不会增加次数，最多受理三次。

单题识别反馈排队及处理期间，批改结果仍可读取，反馈中的题暂时没有确认得分。

超级管理员查询批改记录和详情时，可收到可选的 `onlineReference`（`found`、`url`）。只有已读取并验证同版的公开来源才标记找到。

超级管理员的批改详情可返回整卷 `gradingFailure` 和逐题 `gradingIssues`（每项含 `step`、`reason`）。后者用于未判定或按未作答判错的题，说明题干识别、学生作答、原卷补全或批改依据对应的缺口。

批改失败诊断会将整卷题干和作答识别不足归入识别环节。已有记录的管理端汇总可单独展示这些旧记录，数据库中已有判定保持原样。

上传会从服务端请求记录来源 IP 到内部表。原卷检索不会把该 IP 回传给前端或发送到外部站点。

千问兜底因百炼账户受限而失败时，既有失败字段明确显示 `Arrearage`。

### 每周学情的学科概况

`GET /api/practice/weekly-study` 的响应增加 `subjectResults`，每项包含 `subject`、`graded`、`correct`、`blank` 和 `review`。统计范围与请求的学生、学科和周次一致。学科正确率取 `correct / graded`，未作答和未判定题按原周报口径统计。单科知识点与错题依据继续使用 `points`。

单科请求（指定 `subject`）还返回 `histories` 和 `paperMaps`。例如 `GET /api/practice/weekly-study?subject=JHighSchool_Math&week=2026-11-23`。每条知识点历史包括六周计数、最近 40 条逐题观察、最近 20 次状态变化及诊断依据。变化里可包含距首次观察到答错的天数。试卷作答地图包含已有逐题记录及卷尾空白提示。逐题状态为 `correct`、`wrong`、`blank` 或 `uncertain`，通过 `practiceId` 和 `questionId` 定位原题。两道不同题连续给出同向结果才改变掌握状态，重复题按题目 ID 或去除空白后完全相同的题面识别。关联新题沿用 `t_similar_written_review`，需先执行已有 `sql/add_similar_written_review.sql`。

### 批改详情的题目复杂度

`GET /api/practice/result/{practiceId}` 的 `questions[]` 增加 `cognitiveComplexity`。值 1 表示直接应用，2 表示变形，3 表示拓展，空值表示暂未标记。既有 `difficulty` 字段保留原用途。详情页按低、中、高复杂度分组，正确率分母包含已判错的题和未作答题，暂无法判定的题单列。

### 机构容量

`GET /api/saas/tenant/page` 和 `GET /api/saas/tenant/{id}` 返回实际用量 `studentCount`、`teacherCount`、`apiCallUsed`、`storageUsed`。原图用量显示为向上取整的 MB。机构创建账号、批量导入、邀请码入学、上传练习和 AI 操作触及上限时返回业务错误。超额情形仍可查阅已有数据。批量导入超额时回滚整批。

`GET /api/dashboard?days=7` 返回 `ocrUsage`，按识别服务汇总试卷调用记录。每项包含 `provider`、`today`、`period`、`rejected` 和 `unknown`。拒绝和回执未确认均按所选周期统计。平台管理员可看全平台，机构管理员可看本机构，其他账号只看本账号在当前机构范围内的试卷。该汇总沿用 `t_token_usage`，和按业务请求扣减的机构 AI 额度分别计算。

控制台的 `zxxkUsage` 按权限范围和所选周期汇总试卷补全日志，各项包含 `action`、`today`、`period`。公开原卷下载并读取以学科网电子原卷解析成功为准。查询、候选版本和会员下载未接入按各自事件计数。

超级管理员调用 `GET /api/practice/mistakes?pageNum=1&pageSize=10` 可查看全平台已批改练习的错题，`studentId` 可用于缩小范围。机构管理员默认查看本机构学生的错题。教师和学生继续沿用各自的数据权限。

错题集和批改记录可按学科分类查询，例如 `GET /api/practice/mistakes?discipline=Math&pageNum=1` 和 `GET /api/practice/records?discipline=Math&pageNum=1`。分类包含该科的初高中记录及同科旧编码，筛选后分页。批改记录原有的 `subject` 仍可用于精确匹配学段和学科。

用户管理通过 `POST /api/user/page` 按角色查询后分页，例如请求字段 `{"role":"TEACHER","pageNum":1,"pageSize":10}`。`role=ADMIN` 同时包含机构管理员的历史编码 `TENANT_ADMIN` 和 `INSTITUTION_ADMIN`。省略角色时查询全部角色。

试卷上传的 `subject` 可使用小学语文 `PrimarySchool_Chinese`、小学数学 `PrimarySchool_Math` 或小学英语 `PrimarySchool_English`。初高中沿用原学段学科编码。试卷列表可只按学段筛选，例如 `GET /api/practice/records?schoolStage=PrimarySchool&pageNum=1`。若同时提供 `subject`，按具体学科继续筛选。

`GET /api/practice/assignments/report` 返回最近 100 份已发布班级试卷的真实交卷和作答统计，支持 `className` 模糊搜索。超级管理员查看全平台，机构管理员限本机构。学生试卷列表增加 `practiceStatus`。已交卷的批改失败后可上传补传图，系统保留首次提交时间和旧批改记录，班级试卷指向新任务。

`GET /api/practice/weekly-study/plan` 读取缓存计划或返回规则计划。`POST` 显式生成 AI 计划，并在缓存未命中时占用目标机构额度。学情报告增加 `reviewActivity`。学生本人使用 `GET /api/practice/review/progress` 读取进度，使用 `POST` 保存一次复习记录，每个考点每天只保存一次。复习记录包括原题关联及作答或自评结果。

机构基本信息接口返回本机构 `capacity`，含学生、教师、月度 AI 请求和原图存储的当前用量及上限。班级试卷报告可展开查看各题型正确率和多人做错的题号。

学生班级试卷列表的 `practicePartial` 表示已完成处理但部分题目或页面仍无法判定。新批改中整卷无法判定时返回失败状态并保留逐题诊断，班级交卷可补传。同类解答题正在处理时，重复请求提示稍后查看，已完成的重复请求返回原练习编号。


批改实时通知的轮询间隔为 5 秒；套餐用量仅固化已得到明确判定的完整批改。单题重跑未确认题目身份时，练习仍可显示已完成的旧结果，并通过 `errorMsg` 提供本次失败原因。


练习重跑和识别反馈需要可用的批改套餐额度。人工补判使整卷满足结算条件时，同步校验并固化额度。余额不足时操作失败并保留此前结果。


上传、重跑或人工补判依赖的结算视图不可用时，接口返回「批改服务尚未就绪，请稍后重试」，本次操作回滚。


登录和登出的请求与响应格式不变。Java 节点需要同步更新 Redis 会话键格式。JWT 有效期必须是大于零的毫秒值。


批改实时连接在暂时无法读取认证依赖时返回 WebSocket 服务器错误关闭码。认证或权限未通过仍返回策略拒绝关闭码。


首次整卷识别已经写入题目和作答、但所有题均待定时，具备原有权限的人工判分人员也可逐题处理。最后一道题获得明确判定后，整卷转为完成，套餐仍按共享结算视图检查。


举一反三书面判定结果不属于人工判分入口。人工判分页列表、图片和提交均执行该限制。


批改详情的 `correctRate` 只统计已有明确对错或确认空白的题。全部待定时返回 `null`。历史作答若缺少判定状态但有明确正误，仍参与统计。

批改结果接口 `GET /api/practice/result/{practiceId}` 的 `questions` 同时提供题型代码 `type`、题型名称 `typeName` 和逐题复杂度 `cognitiveComplexity`。复杂度为 1、2、3 或空，空表示尚无有效标记。

超级管理员可在批改结果页修改已有逐题判定。提交同一人工判分接口时可用 `verdict` 指定 `correct`、`wrong` 或 `blank`，并提供学生作答与修改依据。提交后更新整卷统计和审计记录。

批改结果详情返回练习的 subject 科目代码。化学科目在题干、选项、作答和解析中启用化学式排版。

批改结果题目可包含 `originalDisplayContent`，仅用于化学和物理的电子原题展示。字段为空时，使用现有授权切片接口展示原题。

超级管理员可以通过 `GET /api/dashboard/paper-source-accounts` 查看试卷来源网站和注册情况。用 `PUT /api/dashboard/paper-source-accounts/{site}` 提交 `{"status":"registered"}` 更新状态。其他可选值是 `unknown` 和 `not_registered`。注册状态由管理员确认，后台接入信息由服务端提供。不接收第三方账号凭证。

逐题更正沿用 `POST /api/practice/{practiceId}/manual-grading/{questionId}`。可随 `verdict` 提交 `webReview` 中的题型、题干、选项、标准答案、解题步骤和知识点，并可提交 `complexity`、`errorReason` 和 `feedback`。超级管理员直接可用。机构管理员与教师需先获得角色权限「修改批改内容」和批改写权限，并受现有练习范围限制。学生不能使用该接口。

周报返回题目复杂度分组 `complexityResults`、题目难度分组 `difficultyResults`（`level` 1 简单、2 中等、3 困难，0 为未标注；每档含 `graded`、`correct`、`blank`、`review`）和可追溯的复习自查记录 `reviewEvidence`。上课记录通过 `PUT /api/class-record/{id}/absent` 登记缺勤，缺勤状态为 6。

`GET /api/practice/weekly-study` 新增 `masteryPoints`：近 30 天出现答错、空白或未判定记录的知识点全量列出，按「未掌握 → 遗忘 → 待巩固 → 粗心 → 已掌握 → 待评估」排序，同一状态按最近错误时间倒序。每项包含 `id`、`name`、`subject`、`status`、`flag`（`粗心` 时非空）、`trend`（本期 30 天与上一 30 天的加权正确率对比，`↑/→/↓`）、`rate`（加权正确率百分数）、`sampleCount`、`recentCount`、`recentCorrect`（近 10 次）、`lastWrongAt`、`lastCause`、`causes`（错因分布）和 `evidence`（最多 10 道错题，可复用错题集查询）。

状态按近 180 天作答计算：`w = exp(-Δ天 / 60)`，加权正确率 `p = Σw·s / Σw`；样本少于 2 次为「待评估」，`p < 0.6` 为「未掌握」，`0.6 ≤ p < 0.85` 为「待巩固」，`p ≥ 0.85` 且最近一次答对为「已掌握」。`p ≥ 0.85` 但最近一次答错时，距统计截止日不足 14 天标记 `flag=粗心`（状态仍为已掌握），14 至 45 天为「待巩固」，45 天以上为「遗忘」。最近错因为「概念不清」时状态降一档。阈值可在 `application.yml` 的 `practice.mastery` 覆盖：`window-days`、`decay-days`、`min-samples`、`weak-rate`、`mastered-rate`、`careless-days`（默认 14）、`forget-days`（默认 45）。

批改写回的 `error_reason` 统一以固定标签开头：`【计算错误】【概念不清】【步骤缺失】【审题错误】【未作答】`，前端按标签展示错因分类与颜色。

`weekly-study` 的 `causes[].name` 与上述固定标签保持一致（另有 `其他`、`未归类`）；旧数据按 `error_type` 关键词归一。人工改判提交的错因若没有标签，服务端会自动补上可归类的标签并同步 `error_type`，人工改判只更新知识点名称时会保留原有掌握情况、小问证据和应用复杂度。

排课管理员通过 `GET /api/course/schedule/availability/{teacherId}` 查询教师可用时段，使用同路径的 `PUT` 保存北京时间每周可用时段 `windows`。个人头像通过 `GET /api/user/profile/avatar` 读取，通过同路径的 multipart `PUT` 上传。未上传头像的账号读取时返回默认 PNG。机构申请返回回执，申请人可通过 `POST /api/tenant/register/status` 提交回执查询状态。

批改详情中，各科均可返回已核验的 `originalDisplayContent`。作答识别失败使用 `gradeStatus=ungraded`，具体阶段通过管理员可见的 `gradingIssues` 说明。部分完成的批改记录沿用原有状态值，并在 `errorMsg` 中返回待判汇总。

`PUT /api/user/profile` 支持用户修改本人邮箱、地址。机构管理员还可选填 `gender`、`birthday`（YYYY-MM-DD）和 `idCard`。省略身份字段时保留已保存值。提供有效身份证号时校验性别、出生日期，身份证号沿用已有加密写入。

### 到期后的历史访问

`GET /api/billing/me` 返回 `allowed`（是否具备当前付费权限）和 `canViewHistory`（是否可在原数据权限范围内查看历史）。有效账号未续费时，历史列表、详情、原图、错题集、报告和只读进度查询仍可访问。上传、重跑、生成练习等写操作返回 HTTP 402，账号维护和续费入口仍可使用。角色、机构和记录归属校验继续生效。禁用或失效的账号不享有到期后的历史权限。

### 科目开放开关

`GET /api/practice/open-subjects` 返回已开放的学段科目编码。超级管理员通过 `GET /api/saas/ai-runtime/subjects` 查看已开放项，通过 `PUT /api/saas/ai-runtime/subjects` 提交 `{"subject":"JHighSchool_Math","enabled":true}` 切换单项。默认全部关闭，历史记录仍可查看。关闭限制新提交的相关处理任务。

`GET /api/permissions/me` 的 `similarExerciseVisible` 表示同类题功能是否开放，`similarExercise` 表示当前学生能否操作。管理员关闭查看时对所有学生隐藏并拒绝操作。允许查看但未授权操作时，按有效套餐权益判定。

`packageRequiredFeatures` 返回当前套餐明确未开通的计费功能编码，供页面置灰并提示购买。

深度合作机构的学生也可通过 `GET /api/billing/recharge/mine` 查询平台发布的学生套餐，并通过 `POST /api/billing/recharge/mine` 自助提交购买或续费申请。订单由平台审核，不扣机构余额，也不参与推荐优惠。审批时以学生现有会员期限（含机构发放期限）为准。未到期从到期日次日开始计算所购时长，已到期或首次购买从审核通过当日开始。

学生套餐已发布且有效价格大于零时，可自愿购买或续费。账号是否被要求付费只决定访问权限，不阻止自愿购买。

`GET /api/practice/weekly-study` 支持 `period=week|month|quarter`，默认 `week`。`week` 继续接收 ISO 日期，作为统计周期内的任意一天。`current.from` 和 `current.to` 为实际统计边界。响应中的 `pointTrends` 按规范知识点 ID 汇总逐题证据，包含练习完成时间、来源小问、作答表现、依据和该知识点的应用复杂度。每档整题正确率的分母为 `graded + blank`。学习计划接口沿用周口径。

超级管理员通过 `GET /api/saas/ai-runtime/sms` 查看短信模式，通过 `PUT /api/saas/ai-runtime/sms` 提交 `{"enabled":true}` 或 `{"enabled":false}`。响应为 `LIVE`、`DISABLED` 或 `SIMULATED`。更新立即生效。关闭后，个人和机构注册可省略验证码，注册手机号保留未验证状态。手机绑定和短信找回密码仍暂停。公开接口 `GET /api/auth/registration-sms-required` 返回当前注册是否要求短信验证。

`POST /api/practice/upload` 的 multipart 字段 `examTime` 接收北京时间 ISO 本地日期时间，例如 `2026-12-07T09:30:00`。上传页面要求填写。服务端拒绝未来时间，旧客户端省略时仍可上传。周、月、季度学情报告按考试时间归属，未记录考试时间时使用练习完成时间。

机构合作注册 `POST /api/tenant/register` 分开限制短时请求和成功提交。手机号验证、资料校验或入库失败时释放成功提交额度。达到成功提交上限时，HTTP 429 会说明是当前网络还是手机号的额度。

`POST /api/auth/login` 支持通过审核的机构申请登录。请求可提交 `applicationReceipt`（UUID）及 `password`。此时服务端按申请绑定的机构和管理员账号执行正常密码校验及登录限流。回执不作为登录凭证，也不返回手机号。

`GET /api/user/info` 中的身份证号仅返回脱敏值，更新个人资料时省略 `idCard` 表示保留已存证件。机构合作注册的管理员初始地址来自申请；既有此类账号的个人地址为空值时，回显所属机构地址。

学情接口 `GET /api/practice/weekly-study` 返回 `latestAnswerDate`，表示当前学科筛选下、统计期结束日及之前最近一份有逐题作答记录的考试或练习日期。没有符合条件的记录时为 `null`。页面在默认本期无作答时可据此打开最近有记录的周期。

`GET /api/permissions/me` 返回当前已认证账号的 `role`。历史机构管理员角色别名统一返回 `ADMIN`。前端以此决定路由和菜单。

`GET /api/permissions/me` 返回服务端认证得到的 `role`，供前端建立当前会话的菜单和路由权限。

独立教师可调用 `DELETE /api/independent-teacher-invites/roster?studentId=123` 解除自己名册中的关系。独立学生可调用 `DELETE /api/independent-teacher-invites/teachers?teacherId=456` 退出对应教师名册。请求仅操作登录账号参与的关系，可重复调用。
