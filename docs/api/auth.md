# 认证与账号

本文覆盖登录注册、账号资料维护与密码安全。

## 登录页注册与找回密码

个人注册、机构注册和找回密码使用短信验证码。已有开发账号可在登录后补验手机号。
登录手机号尚未验证时无法通过自助找回密码。个人资料中的邮箱为联系信息。

登录和验证码限流使用请求的连接地址。生产环境使用反向代理时，应在可信入口做来源 IP
限流，或在容器中配置只接受可信代理的转发信息，并由入口覆盖客户端传入的转发头。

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

**说明**: 幂等接口。携带有效 Bearer 头时吊销该 token 的服务端会话；未带 token、token 已过期或会话已被清理时同样返回 200，前端只需继续清本地状态，不要据此判断登录态。

**登录态有效期**: JWT 本身默认 7 天（`jwt.expire`），服务端会话 TTL 取「JWT 有效期」与「闲置上限」（`jwt.idle-expire`，默认 30 分钟，可用 `JWT_IDLE_EXPIRE` 覆盖）中较短的一个。会话只由下面的活跃续期接口续期，普通业务请求（含前端轮询）不会续期，因此闲置超过上限后 token 立即失效。

#### 活跃续期（闲置计时）
**端点**: `POST /auth/touch`

**请求体**: 无需请求体，只需 `Authorization: Bearer <token>`

**说明**: 前端仅在**真实用户操作**后按分钟节流调用，用于把会话 TTL 重置为闲置上限。后台轮询、自动刷新不调用此接口。未带 token 或会话已闲置过期时返回 401（`登录已失效，请重新登录`），前端据此清本地登录态并回登录页。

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
    "grade":"初中一年级",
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

## 账号资料与会话

### 个人注册字段与资料更新

个人注册可提交选填 `email`、`idCard`、`gender`（0 未知、1 男、2 女）、`birthday`（YYYY-MM-DD）和 `address`。学生**必填** `grade`，取值为「学段+年级」组合值共 12 个：小学一年级至小学六年级、初中一年级至初中三年级、高中一年级至高中三年级；服务端同时兼容旧写法（一年级、初一、高一）并统一转换为组合值。注册页先选学段再选年级，学段仅用于筛选，不入库。独立教师必填九科之一的 `subject`。提供身份证号时，校验出生日期和性别是否一致，缺失项可由有效证件信息补齐。新增账号的密码统一至少 12 个字符且最多 72 个 UTF-8 字节。既有账号仍使用原密码登录。机构合作注册以申请的管理员姓名初始化联系人。

存量数据迁移脚本为 [migrate_grade_stage_values.sql](../../backend/sql/migrate_grade_stage_values.sql)，同时更新 `t_student_info` 与 `t_user` 的年级。学生个人资料页的年级为只读，来自注册信息，如需调整由教师在学生管理中修改。

`PUT /api/user/profile` 支持用户修改本人邮箱、地址。机构管理员还可选填 `gender`、`birthday`（YYYY-MM-DD）和 `idCard`。省略身份字段时保留已保存值。提供有效身份证号时校验性别、出生日期，身份证号沿用已有加密写入。

`GET /api/user/info` 中的身份证号仅返回脱敏值，更新个人资料时省略 `idCard` 表示保留已存证件。机构合作注册的管理员初始地址来自申请；既有此类账号的个人地址为空值时，回显所属机构地址。

### 会话与登录回执

登录和登出的请求与响应格式不变。Java 节点需要同步更新 Redis 会话键格式。JWT 有效期必须是大于零的毫秒值。

`POST /api/auth/login` 支持通过审核的机构申请登录。请求可提交 `applicationReceipt`（UUID）及 `password`。此时服务端按申请绑定的机构和管理员账号执行正常密码校验及登录限流。回执不作为登录凭证，也不返回手机号。

### 短信模式

超级管理员通过 `GET /api/saas/ai-runtime/sms` 查看短信模式，通过 `PUT /api/saas/ai-runtime/sms` 提交 `{"enabled":true}` 或 `{"enabled":false}`。响应为 `LIVE`、`DISABLED` 或 `SIMULATED`。更新立即生效。关闭后，个人和机构注册可省略验证码，注册手机号保留未验证状态。手机绑定和短信找回密码仍暂停。公开接口 `GET /api/auth/registration-sms-required` 返回当前注册是否要求短信验证。

### 学生端总开关（三级：A > B > C）

学生端是否可用由三级开关共同决定，**默认全部关闭**（表中无记录即视为关闭），修改立即生效：

| 级别 | 范围 | 操作入口与接口 |
|---|---|---|
| A | 全局总开关 | 功能权限管理：`GET/PUT /api/saas/permissions/student-access`，请求体 `{"enabled":true|false}`，仅平台超级管理员 |
| B | 机构批量开关 | 机构列表「学生端控制」：`PUT /api/saas/tenant/{id}/student-access`，请求体 `{"enabled":true|false}`，仅平台超级管理员；机构分页/详情返回 `studentAccessEnabled`。开启时批量把该机构所有学生的 C 置为开启，关闭时批量置为关闭（含独立学生的 `userType` 排除） |
| C | 单个学生 | 学生列表「学生端登录」：`PUT /api/student/{id}/student-access`，请求体 `{"enabled":true|false}`，机构/平台管理员；学生分页/详情返回 `studentAccessEnabled` |

判定规则：非学生角色不受影响；所有学生（含独立学生）统一为 `A && C`，**B 不是登录的必须条件**，仅用于机构级批量操作 C——B 未开启时仍可单独开启某个学生的 C；B 开启期间新加入该机构的学生 C 默认继承为开启（B 关闭时默认关闭）。开启 B 或 C 都要求 A 已开启，否则返回 400「请先开启学生端总开关」；关闭 B/C 不受限。A 关闭后所有学生立即失效，同时全部机构开关 B 与学生开关 C 复位为关闭（重开 A 后需重新开启 B 或 C）。不满足时：学生登录返回 400「学生端暂未开放使用」；`POST /api/auth/register` 的学生自助注册（含机构邀请码注册）仅校验 A，关闭时返回 400 同一提示；公开接口 `GET /api/auth/student-registration-enabled` 返回 A 是否开启，登录页据此在学生端关闭时隐藏「学生」注册身份（独立教师注册不受影响）；已登录学生除登出、活跃续期与 `GET /api/permissions/me` 外的请求返回 403 同一提示。部署时先执行 `sql/add_student_access_rule.sql`。

### 用户管理查询

用户管理通过 `POST /api/user/page` 按角色查询后分页，例如请求字段 `{"role":"TEACHER","pageNum":1,"pageSize":10}`。`role=ADMIN` 同时包含机构管理员的历史编码 `TENANT_ADMIN` 和 `INSTITUTION_ADMIN`。省略角色时查询全部角色。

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
