# 接口文档

本目录按模块拆分接口文档，`backend/API_GUIDE.md` 只保留索引和跨模块说明。

## 模块索引

| 文件 | 覆盖内容 | 主要接口 |
| --- | --- | --- |
| [auth.md](auth.md) | 认证方式落地、账号资料、密码安全 | `/api/auth/login`、`/api/auth/register`、`/api/auth/logout`、`/api/auth/resetPassword/{userId}`、`/api/auth/updateAvatar/{userId}`、`/api/auth/updateUserInfo/{userId}`、`/api/user/profile` |
| [practice.md](practice.md) | 练习上传与重跑、批改详情、人工判分与教师复核、识别反馈、题库与错题、火山引擎 OCR 上线配置 | `/api/practice/upload`、`/api/practice/{id}/rerun`、`/api/practice/result/{practiceId}`、`/api/practice/{practiceId}/manual-grading/{questionId}`、`/api/practice/question-bank/*` |
| [report.md](report.md) | 每周学情、班级试卷报告、家长报告分享与 PDF 导出、家长报告回执 | `/api/practice/weekly-study`、`/api/practice/report-share`、`/api/public/report/{token}`、`/api/public/report/followup` |
| [tenant.md](tenant.md) | 机构容量与用量、到期后的历史访问、科目开放与权限开关、平台收费与套餐、机构与学生批量管理、注册来源 | `/api/saas/tenant/page`、`/api/billing/me`、`/api/practice/open-subjects`、`/api/billing/platform-defaults` |
| [collab.md](collab.md) | 独立教师邀请与名册、协作关系的解除与退出 | `/api/independent-teacher-invites/roster`、`/api/independent-teacher-invites/teachers` |

教师复核的接口在 [practice.md](practice.md) 的「人工判分与教师复核」一节。

## 通用约定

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

鉴权失败按原因区分状态码，客户端据此决定“重新登录”还是“提示越权”：

| 状态码 | 含义 | 前端处理 |
| --- | --- | --- |
| 401 | 未携带 token、token 无效或会话已失效 | 清空本地会话并跳转登录页 |
| 403 | 已登录但角色无权访问该接口 | 保留登录状态，提示无权限 |
| 402 | 已登录但套餐/额度不允许当前操作 | 提示续费，仍可查看历史记录 |

响应体形如 `{"code":401,"message":"登录已失效，请重新登录"}`。
