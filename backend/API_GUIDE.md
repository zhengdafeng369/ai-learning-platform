# API 使用指南

接口文档已按模块拆分，本文件只保留索引与跨模块说明。

## 模块索引

| 文档 | 覆盖内容 |
| --- | --- |
| [接口文档总览](../docs/api/README.md) | 导航页与通用约定：认证方式、响应格式、错误码 401 / 403 / 402 |
| [认证与账号](../docs/api/auth.md) | 手机号登录、注册与找回密码、登出、活跃续期（闲置 30 分钟自动失效）、重置密码、头像、用户信息更新、短信模式、学生端总开关、密码安全 |
| [练习与批改](../docs/api/practice.md) | 上传与重跑、批改状态与结算、批改详情、人工判分与教师复核、识别不准确反馈、题库与错题、错题集复习状态机、火山引擎 OCR 上线 |
| [报告](../docs/api/report.md) | 每周学情（`subjectResults` / `baseline` / `histories` / `paperMaps` / `weeklyTrend`）、班级试卷报告、家长报告分享与 PDF 导出、家长报告回执 |
| [机构与配置](../docs/api/tenant.md) | 机构容量与用量、到期后的历史访问、科目开放开关、平台收费默认方案、机构与学生批量管理、注册来源 |
| [协作](../docs/api/collab.md) | 独立教师邀请与名册、关系解除与退出 |

技术实现细节（密码安全、认证与授权、数据库操作）见 [认证与账号](../docs/api/auth.md)。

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
