# 协作

本文覆盖独立教师与独立学生之间的邀请名册及关系解除。

## 独立教师邀请与名册

独立教师用 `GET/POST /api/independent-teacher-invites/roster` 查看名册、生成或更换邀请码。独立学生通过 `POST /preview` 核对教师，再以同一码和 `teacherId` 调用 `POST /join`；`GET /teachers` 查看已加入的教师。邀请名册与机构归属、历史学情读取权限相互独立。

## 解除与退出

独立教师可调用 `DELETE /api/independent-teacher-invites/roster?studentId=123` 解除自己名册中的关系。独立学生可调用 `DELETE /api/independent-teacher-invites/teachers?teacherId=456` 退出对应教师名册。请求仅操作登录账号参与的关系，可重复调用。
