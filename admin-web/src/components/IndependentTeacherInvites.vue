<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { inviteRoster, renewTeacherInvite, joinedTeachers, previewTeacherInvite, joinTeacherInvite, removeInvitedStudent, leaveIndependentTeacher, type InvitedMember } from '@/api/independentTeacher'

const props = defineProps<{ teacher?: boolean }>()
const code = ref('')
const members = ref<InvitedMember[]>([])
const busy = ref(false)

async function load() {
  if (props.teacher) {
    const { data } = await inviteRoster()
    code.value = data.code ?? ''
    members.value = data.members
  } else {
    members.value = (await joinedTeachers()).data
  }
}

async function renew() {
  busy.value = true
  try {
    if (code.value) await ElMessageBox.confirm('换码后，之前发送的邀请失效，已加入的学生继续保留。', '更换邀请码')
    code.value = (await renewTeacherInvite()).data
  } catch { /* 取消或由请求层显示错误 */ }
  finally { busy.value = false }
}

async function join() {
  busy.value = true
  try {
    const { value } = await ElMessageBox.prompt('请向你的独立教师索取邀请码。', '加入教师名册', {
      inputValidator: value => /^[a-f0-9]{24}$/i.test(value?.trim() || '') || '请输入 24 位教师邀请码',
      confirmButtonText: '核对教师', cancelButtonText: '取消'
    })
    const entered = value.trim()
    const { data } = await previewTeacherInvite(entered)
    await ElMessageBox.confirm(
      `将姓名加入「${data.name}」的学生名册？你的机构归属和历史学习记录权限保持原样。`, '确认加入',
      { confirmButtonText: '确认加入', cancelButtonText: '取消' }
    )
    await joinTeacherInvite(entered, data.id)
    await load()
    ElMessage.success('已加入教师名册')
  } catch { /* 取消或由请求层显示错误 */ }
  finally { busy.value = false }
}
async function unlink(member: InvitedMember) {
  if (busy.value) return
  busy.value = true
  try {
    await ElMessageBox.confirm(`解除与「${member.name}」的师生关系？`, '解除师生关系', {
      confirmButtonText: '解除', cancelButtonText: '取消',
    })
    if (props.teacher) await removeInvitedStudent(member.id)
    else await leaveIndependentTeacher(member.id)
    members.value = members.value.filter(item => item.id !== member.id)
    ElMessage.success('已解除师生关系')
  } catch { /* 取消或由请求层显示错误 */ }
  finally { busy.value = false }
}

onMounted(() => { void load().catch(() => {}) })
</script>

<template>
  <section class="invite-panel">
    <h3>{{ teacher ? '邀请学生' : '我的独立教师' }}</h3>
    <template v-if="teacher">
      <p>把邀请码交给独立学生。学生登录后，在「充值权限」的「我的独立教师」中确认加入。</p>
      <el-space wrap>
        <el-input v-if="code" :model-value="code" readonly aria-label="独立教师邀请码" />
        <el-button :loading="busy" @click="renew">{{ code ? '更换邀请码' : '生成邀请码' }}</el-button>
      </el-space>
    </template>
    <el-button v-else :loading="busy" @click="join">加入教师名册</el-button>
    <p v-if="members.length">{{ teacher ? '已加入的学生' : '已加入的教师' }}</p>
    <ul v-if="members.length">
      <li v-for="member in members" :key="member.id">
        {{ member.name }}
        <el-button link type="danger" :disabled="busy" @click="unlink(member)">解除关系</el-button>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.invite-panel { margin-block: 12px; padding: 12px 16px; border: 1px solid var(--el-border-color-light); border-radius: 8px; }
.invite-panel h3 { margin: 0 0 8px; }
.invite-panel p { color: var(--el-text-color-secondary); }
</style>
