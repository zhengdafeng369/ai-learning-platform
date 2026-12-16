import { computed, ref } from 'vue'
import { useRoute, useRouter, type RouteLocationRaw } from 'vue-router'
import { usePermissionStore } from '@/stores/permission'
import {
  Calendar, ChatLineSquare, DataAnalysis, Document, DocumentChecked, Edit, Folder, Grid, HomeFilled, InfoFilled,
  List, MagicStick, Menu, Money, Monitor, Notebook, OfficeBuilding, Present, School, SetUp, Setting,
  Timer, Tools, Upload, User, UserFilled, Wallet
} from '@element-plus/icons-vue'

const menuIcons = {
  Calendar, ChatLineSquare, DataAnalysis, Document, DocumentChecked, Edit, Folder, Grid, HomeFilled, InfoFilled,
  List, MagicStick, Menu, Money, Monitor, Notebook, OfficeBuilding, Present, School, SetUp, Setting,
  Timer, Tools, Upload, User, UserFilled, Wallet
}

export function menuIcon(name?: string) {
  return menuIcons[name as keyof typeof menuIcons] || Menu
}

export type Crumb = { label: string; to: RouteLocationRaw }

/** 侧边导航与顶部栏共用的路由派生状态（菜单、面包屑、折叠与前进后退可用性）。 */
export function useLayoutNavigation() {
  const route = useRoute()
  const router = useRouter()
  const permissionStore = usePermissionStore()

  const isCollapse = ref(false)
  const mobileMenuOpen = ref(false)
  const menuList = computed(() => permissionStore.menuList)
  const studentReport = computed(() => route.name === 'ReportParent' || route.name === 'ReportStudent')
  const detailParent = computed(() => {
    if (studentReport.value) return '/student/list'
    if (route.name === 'ExamUpload' && route.query.from === 'ExamRecord') return '/exam/record'
    if (route.name === 'EduPlan') return '/edu/class'
    if (route.name === 'CourseRecord' && route.query.from === 'teacher-list') return '/teacher/list'
    return ''
  })
  const activeMenu = computed(() => detailParent.value || route.path)
  const canGoBack = computed(() => Boolean(route.fullPath && router.options.history.state.back))
  const canGoForward = computed(() => Boolean(route.fullPath && router.options.history.state.forward))
  const breadcrumbs = computed<Crumb[]>(() => {
    const result: Crumb[] = [{ label: '首页', to: '/' }]
    const studentRecords = route.query.from === 'student-list' && (route.name === 'ExamRecord' || route.name === 'ExamResult')
    const path = studentRecords ? '/student/list' : activeMenu.value
    const group = menuList.value.find(item => item.children?.some(child => child.path === path))
    if (group) result.push({ label: group.meta.title, to: group.path })
    if (studentRecords) {
      result.push({ label: '学生列表', to: { name: 'StudentList' } })
      if (route.name === 'ExamResult') result.push({ label: '批改记录', to: { name: 'ExamRecord',
        query: { studentId: route.query.studentId, from: 'student-list' } } })
    } else if (detailParent.value) {
      const parent = group?.children?.find(item => item.path === path) ?? menuList.value.find(item => item.path === path)
      if (parent) result.push({ label: parent.meta.title, to: parent.path })
    } else if (route.name === 'ExamResult') {
      const source = route.query.from
      if (source === 'ReportStudent' && typeof route.query.studentId === 'string') {
        result.push({ label: '学生列表', to: { name: 'StudentList' } },
          { label: '学生侧写', to: { name: 'ReportStudent', query: { studentId: route.query.studentId } } })
      } else if (source === 'ReportMine') {
        result.push({ label: '我的学情报告', to: { name: 'ReportMine' } })
      } else {
        const entries = menuList.value.flatMap(item => item.children ?? [item])
        const records = entries.find(item => item.path === '/exam/record')
          ?? entries.find(item => item.path === '/exam/correct')
        if (records) result.push({ label: records.meta.title, to: { path: records.path, query: { studentId: route.query.studentId } } })
      }
    } else if (route.name === 'FinanceAccess' && !group && menuList.value.some(item => item.path === '/finance')) {
      result.push({ label: '收费管理', to: '/finance' })
    }
    const currentTitle = route.meta.navigationGroup
      ? menuList.value.find(item => item.path === route.path)?.meta.title
      : (menuList.value.flatMap(item => item.children ?? [item]).find(item => item.path === route.path)?.meta.title ?? route.meta.title)
    if (typeof currentTitle === 'string') result.push({ label: currentTitle, to: route.fullPath })
    return result
  })

  function toggleNavigation() {
    if (window.matchMedia('(max-width: 720px)').matches) {
      mobileMenuOpen.value = !mobileMenuOpen.value
      if (mobileMenuOpen.value) isCollapse.value = false
    } else {
      isCollapse.value = !isCollapse.value
    }
  }

  return {
    isCollapse, mobileMenuOpen, menuList, activeMenu, canGoBack, canGoForward, breadcrumbs, toggleNavigation,
  }
}
