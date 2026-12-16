/**
 * 学生分配教师的组合式函数模块。
 *
 * 职责：分配弹窗状态、已关联教师列表、可选教师搜索，以及分配 / 解除分配。
 * 依赖接口：@/api/student 的 studentTeachers / assignStudentTeacher / unassignStudentTeacher，
 * @/api/teacher 的 teacherPage（教师搜索）。
 * 生命周期：无定时器与全局监听；搜索用自增序号丢弃过期响应，不需要额外清理。
 */
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  assignStudentTeacher, studentTeachers, unassignStudentTeacher, type StudentInfo, type StudentTeacher
} from '@/api/student'
import { teacherPage, type TeacherInfo } from '@/api/teacher'

/**
 * 学生分配教师的弹窗状态：已关联教师、可选教师搜索与分配 / 解除分配。
 * 副作用：打开弹窗与保存时都会发请求；失败时由请求层提示。
 * @returns 弹窗状态与操作方法（成员含义见各自声明处）。
 */
export function useStudentAssignments() {
  /** 当前正在分配教师的学生。 */
  const assignmentStudent = ref<StudentInfo>()
  /** 分配弹窗是否可见。 */
  const assignmentsVisible = ref(false)
  /** 该学生当前已关联的教师（含直接分配与继承）。 */
  const assignedTeachers = ref<StudentTeacher[]>([])
  /** 教师下拉的可选结果（已排除直接分配的教师）。 */
  const teacherOptions = ref<TeacherInfo[]>([])
  /** 选中的待分配教师 ID。 */
  const teacherId = ref<string>()
  /** 关联关系或分配操作是否在加载，用于禁用弹窗内操作。 */
  const loadingAssignments = ref(false)
  /** 教师搜索是否进行中。 */
  const searchingTeachers = ref(false)
  let searchGeneration = 0

  /**
   * 按关键字搜索教师（只查启用状态，取前 20 条）。
   * @param query 教师姓名关键字，空串表示取前 20 条。
   * 副作用：写 teacherOptions；直接分配的教师会被排除，避免重复分配。
   */
  async function searchTeachers(query: string) {
    const generation = ++searchGeneration
    searchingTeachers.value = true
    try {
      const { data } = await teacherPage({ userName: query || undefined, status: 1, pageNum: 1, pageSize: 20 })
      if (generation === searchGeneration) teacherOptions.value = data.records.filter(
        teacher => !assignedTeachers.value.some(t => t.directlyAssigned && t.id === String(teacher.id))
      )
    } catch {
      if (generation === searchGeneration) teacherOptions.value = []
    } finally {
      if (generation === searchGeneration) searchingTeachers.value = false
    }
  }

  /**
   * 打开分配弹窗：先取该学生已关联的教师，再加载教师候选。
   * @param row 目标学生。
   * 副作用：发请求；取数失败时直接关闭弹窗，避免展示空列表。
   */
  async function openAssignments(row: StudentInfo) {
    assignmentStudent.value = row
    teacherId.value = undefined
    teacherOptions.value = []
    assignedTeachers.value = []
    assignmentsVisible.value = true
    loadingAssignments.value = true
    try {
      assignedTeachers.value = (await studentTeachers(row.id)).data
      await searchTeachers('')
    } catch {
      assignmentsVisible.value = false
    } finally {
      loadingAssignments.value = false
    }
  }

  /**
   * 保存分配：传入 remove 时解除该教师的直接分配，否则把选中教师分配给当前学生。
   * @param remove 要解除的已关联教师；省略表示新增分配。
   * 副作用：发请求、重新拉取关联列表、提示结果；失败由请求层提示。
   */
  async function saveAssignment(remove?: StudentTeacher) {
    const student = assignmentStudent.value
    const selected = teacherId.value
    if (!student || (!remove && selected === undefined)) return
    loadingAssignments.value = true
    try {
      if (remove) await unassignStudentTeacher(student.id, remove.id)
      else if (selected !== undefined) await assignStudentTeacher(student.id, selected)
      assignedTeachers.value = (await studentTeachers(student.id)).data
      teacherId.value = undefined
      await searchTeachers('')
      ElMessage.success(remove ? '已解除直接分配' : '已分配教师')
    } catch {
      // Request layer displays API errors.
    } finally {
      loadingAssignments.value = false
    }
  }

  return {
    assignmentStudent, assignmentsVisible, assignedTeachers, teacherOptions, teacherId,
    loadingAssignments, searchingTeachers, searchTeachers, openAssignments, saveAssignment
  }
}
