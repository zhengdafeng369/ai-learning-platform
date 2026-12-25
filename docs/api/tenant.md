# 机构与配置

本文覆盖机构容量与用量、到期后的历史访问、科目与权限开关、平台收费、机构与账号批量管理，以及注册来源。

## 机构容量

`GET /api/saas/tenant/page` 和 `GET /api/saas/tenant/{id}` 返回实际用量 `studentCount`、`teacherCount`、`apiCallUsed`、`storageUsed`。原图用量显示为向上取整的 MB。机构创建账号、批量导入、邀请码入学、上传练习和 AI 操作触及上限时返回业务错误。超额情形仍可查阅已有数据。批量导入超额时回滚整批。

机构基本信息接口返回本机构 `capacity`，含学生、教师、月度 AI 请求和原图存储的当前用量及上限。班级试卷报告可展开查看各题型正确率和多人做错的题号。

## 用量与来源汇总

`GET /api/dashboard?days=7` 返回 `ocrUsage`，按识别服务汇总试卷调用记录。每项包含 `provider`、`today`、`period`、`rejected` 和 `unknown`。拒绝和回执未确认均按所选周期统计。平台管理员可看全平台，机构管理员可看本机构，其他账号只看本账号在当前机构范围内的试卷。该汇总沿用 `t_token_usage`，和按业务请求扣减的机构 AI 额度分别计算。

控制台的 `zxxkUsage` 按权限范围和所选周期汇总试卷补全日志，各项包含 `action`、`today`、`period`。公开原卷下载并读取以学科网电子原卷解析成功为准。查询、候选版本和会员下载未接入按各自事件计数。

超级管理员可以通过 `GET /api/dashboard/paper-source-accounts` 查看试卷来源网站和注册情况。用 `PUT /api/dashboard/paper-source-accounts/{site}` 提交 `{"status":"registered"}` 更新状态。其他可选值是 `unknown` 和 `not_registered`。注册状态由管理员确认，后台接入信息由服务端提供。不接收第三方账号凭证。

## 机构与排课配置

排课管理员通过 `GET /api/course/schedule/availability/{teacherId}` 查询教师可用时段，使用同路径的 `PUT` 保存北京时间每周可用时段 `windows`。个人头像通过 `GET /api/user/profile/avatar` 读取，通过同路径的 multipart `PUT` 上传。未上传头像的账号读取时返回默认 PNG。机构申请返回回执，申请人可通过 `POST /api/tenant/register/status` 提交回执查询状态。

## 到期后的历史访问

`GET /api/billing/me` 返回 `allowed`（是否具备当前付费权限）和 `canViewHistory`（是否可在原数据权限范围内查看历史）。有效账号未续费时，历史列表、详情、原图、错题集、报告和只读进度查询仍可访问。上传、重跑、生成练习等写操作返回 HTTP 402，账号维护和续费入口仍可使用。角色、机构和记录归属校验继续生效。禁用或失效的账号不享有到期后的历史权限。

## 科目开放与权限开关

### 科目开放开关

`GET /api/practice/open-subjects` 返回已开放的学段科目编码。超级管理员通过 `GET /api/saas/ai-runtime/subjects` 查看已开放项，通过 `PUT /api/saas/ai-runtime/subjects` 提交 `{"subject":"JHighSchool_Math","enabled":true}` 切换单项。默认全部关闭，历史记录仍可查看。关闭限制新提交的相关处理任务。批改记录和错题集的学科分类筛选项只展示当前已开放学科对应的大类，关闭学科不删除历史记录。

`GET /api/permissions/me` 的 `similarExerciseVisible` 表示同类题功能是否开放，`similarExercise` 表示当前学生能否操作。管理员关闭查看时对所有学生隐藏并拒绝操作。允许查看但未授权操作时，按有效套餐权益判定。

`packageRequiredFeatures` 返回当前套餐明确未开通的计费功能编码，供页面置灰并提示购买。

### 权限与角色

`GET /api/permissions/me` 返回当前已认证账号的 `role`。历史机构管理员角色别名统一返回 `ADMIN`。前端以此决定路由和菜单。

`GET /api/permissions/me` 返回服务端认证得到的 `role`，供前端建立当前会话的菜单和路由权限。

`GET /api/permissions/me` 返回 `studentAccessEnabled` 表示当前登录学生是否被允许使用学生端（学生端三级开关 A > B > C 合并后的结果）；不允许时前端清理学生会话并回到登录页提示。三级开关的入口与接口见 [认证与账号](auth.md)。

## 平台收费与套餐

### 平台收费默认方案

以下接口仅供超级管理员操作。 `GET /api/billing/platform-defaults` 返回 `general`（已发布的首单 `discountPercent` 和 `rebatePercent`，未发布时为 null）及 `deepPrices`（按 50、200、500 学生月门槛顺序排列）。

`PUT /api/billing/platform-defaults/{audience}` 在同一事务保存 `policy` 和 `plans`。`INSTITUTION` 需同时提交 `general`。首单条件用于后续机构审核表单预填，审核人可调整，既有机构沿用已确认的合同条件。

`PUT /api/billing/platform-defaults/deep-prices` 接收三个元／学生月价格组成的数组。仅保存待启用草稿，采购和学生开通流程仍读取原有合作条款。

收费标准页使用 `PUT /api/billing/configuration/{audience}` 提交同一个 `policy`、`plans` 及可选 `general` 请求，在一个事务内发布。权限与原收费规则及套餐接口一致，机构管理员应用于本机构，只有超级管理员可发布额度及一般合作默认条款。收费标准页读取现行配置，载入推荐值仅修改页面草稿。

### 学生充值与套餐购买

学生充值页接口返回 `institutionName`（实际机构归属）和 `canBindInvite`（能否补绑一般合作推荐）。`POST /api/billing/recharge/mine/bind-invite` 接受 `inviteCode`。独立学生可在无缴费及待审核订单、且未绑定时补绑一次。绑定不变更租户。

深度合作机构的学生也可通过 `GET /api/billing/recharge/mine` 查询平台发布的学生套餐，并通过 `POST /api/billing/recharge/mine` 自助提交购买或续费申请。订单由平台审核，不扣机构余额，也不参与推荐优惠。审批时以学生现有会员期限（含机构发放期限）为准。未到期从到期日次日开始计算所购时长，已到期或首次购买从审核通过当日开始。

学生套餐已发布且有效价格大于零时，可自愿购买或续费。账号是否被要求付费只决定访问权限，不阻止自愿购买。

### 临时试用

`GET /api/billing/trial-grants` 列出未到期的临时试用；`POST /api/billing/trial-grants/{audience}/{id}` 以 `{expiresAt}` 发放或顺延；`DELETE` 同一路径撤销。三个接口仅超级管理员可调用，`audience` 取 `STUDENT`、`TEACHER`、`INSTITUTION`。

到期日必须落在今天起一年内，服务端按当天 `23:59:59` 保存，因此到期日当天仍然有效。临时试用优先于收费规则里的新用户试用，命中时 `GET /api/billing/me` 返回原因为「临时试用」并带到期日；撤销或到期后立即回到按收费规则判定。同一对象重复发放覆盖原到期日，不累加时长。

### 权限边界

会员收费的配置、审批与结算只归超级管理员。`/api/billing/**` 在安全层要求 `SUPER_ADMIN`，服务层另有平台校验，两层同时生效。

机构管理员仍可使用自助入口（`GET /api/billing/me`、`/api/billing/recharge/mine*`）查看自己的会员状态、提交续费申请、绑定邀请码，但不再能修改收费规则与套餐、审核充值订单、登记缴费、设置免收费、查看缴费记录、管理合作返点或发放临时试用；这些页面也会从菜单中隐藏。

充值申请统一落在平台范围（`scope_id=0`）由平台受理。此前机构学生提交的申请会落在机构范围，机构失去审批权后将无人可审，因此提交时统一改为平台范围。

### 成员会员概览

`GET /api/billing/members?tenantId=&query=` 只读返回机构信息与该机构学生、教师的会员状态，供机构管理员排课与催缴使用。

机构管理员只能看到自己机构，传入其他 `tenantId` 会被忽略；平台管理员必须显式传 `tenantId`，否则返回「请指定机构」。`organization.subscriptionUntil` 是机构订阅到期日，为空表示该机构无需订阅（深度合作、免收费或尚未开通）。

每位成员返回 `state`、`source` 与 `validUntil`：

| state | 含义 |
|---|---|
| `paid` | 已缴费或机构开通，`source` 区分「个人缴费」与「机构开通」 |
| `trial` | 临时试用（`source` 为「临时试用」）或新用户试用 |
| `free` | 免收费或该角色无需付费（如未发布教师收费规则） |
| `expired` | 已过期 |

判定顺序与访问控制一致：临时试用 → 免收费/无需付费 → 已缴费或机构开通 → 新用户试用 → 已过期。与 `GET /api/billing/me` 的区别是这里按机构批量返回，最多 200 名成员，可按姓名过滤；它不改变任何访问判定，仅用于展示。

每位成员还返回 `usable` 与 `reason`，这是与访问控制同序的**总判定**：

- 机构被禁用或机构订阅到期时，全员不可用；
- 非深度合作机构的学生与教师，若没有个人缴费，需机构自身可用（否则继承机构的原因）；
- 深度合作学生即使政策显示免费，也必须由机构开通，否则不可用；
- 个人缴费或机构开通优先于新用户试用与临时试用，`validUntil` 取两者较晚者。

`reason` 给出具体原因（如「机构订阅已到期」「请联系机构开通会员」「账号未缴费或使用期已到期」）。`state` 与 `source` 只用于展示，实际能否使用以 `usable` 为准。

## 机构与学生批量管理

`GET /api/user/info` 对机构成员返回当前机构名称 `tenantName`。教师批量创建使用 `POST /api/teacher/import`，请求为 `{tenantId, teachers}`，每行采用新增教师 DTO。平台管理员需选目标机构，机构管理员由服务端限定为本机构。每次 1 至 100 行，任一行失败整批回滚。

`POST /api/student/import` 批量创建学生，接收新增学生 DTO 数组，每次 1 至 100 行。平台管理员须为每行指定同一个所属机构，机构管理员的账号归属由当前会话限定。接口复用单个学生创建规则，任何一行失败则整批回滚，并返回对应的 CSV 行号。

超级管理员使用 `POST /api/saas/tenant/import` 批量新增机构。请求为 `{packageId, institutions}`，每行沿用单个机构新增字段，容量规格由批次指定。最多 100 家，任一行失败则回滚该批全部机构和管理员。机构创建后可在机构管理中确认合作模式。

机构合作注册 `POST /api/tenant/register` 分开限制短时请求和成功提交。手机号验证、资料校验或入库失败时释放成功提交额度。达到成功提交上限时，HTTP 429 会说明是当前网络还是手机号的额度。

## 注册来源

学生、教师、用户和机构的管理查询可返回 `registrationSource`。取值为 `LOGIN_PAGE`（登录页个人注册）、`INSTITUTION_APPLICATION`（公开机构申请，经审核开通）、`INSTITUTION_CREATED`（机构管理员创建或导入）和 `PLATFORM_CREATED`（超级管理员开通）。历史记录未核实时为空。来源由创建请求的服务端入口确定，后续归属变化不覆盖来源。部署前执行 `sql/add_registration_source.sql`。
