import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  assignStudentTeacher, studentTeachers, unassignStudentTeacher, type StudentInfo, type StudentTeacher
} from '@/api/student'
import { teacherPage, type TeacherInfo } from '@/api/teacher'

/** 学生分配教师的弹窗状态：已关联教师、可选教师搜索与分配 / 解除分配。 */
export function useStudentAssignments() {
  const assignmentStudent = ref<StudentInfo>()
  const assignmentsVisible = ref(false)
  const assignedTeachers = ref<StudentTeacher[]>([])
  const teacherOptions = ref<TeacherInfo[]>([])
  const teacherId = ref<string>()
  const loadingAssignments = ref(false)
  const searchingTeachers = ref(false)
  let searchGeneration = 0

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
