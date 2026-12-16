/**
 * 布局导航的组合式函数模块：侧边菜单、面包屑、折叠状态与前进后退可用性。
 *
 * 依赖：菜单数据来自权限 store（permission.menuList），路由状态来自 vue-router。
 * 生命周期：只做派生计算，无定时器、无全局监听，不需要清理。
 */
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

/**
 * 按名称取菜单图标组件。
 * @param name 菜单配置里的图标名，必须是 menuIcons 中的键。
 * @returns 匹配的图标组件；名称缺失或未知时回退为 Menu 图标。
 */
export function menuIcon(name?: string) {
  return menuIcons[name as keyof typeof menuIcons] || Menu
}

/** 面包屑项：label 为展示文案，to 为点击跳转目标。 */
export type Crumb = { label: string; to: RouteLocationRaw }

/**
 * 侧边导航与顶部栏共用的路由派生状态（菜单、面包屑、折叠与前进后退可用性）。
 * @returns 折叠 / 移动端菜单状态、菜单树、激活菜单与面包屑（成员含义见各自声明处）。
 */
export function useLayoutNavigation() {
  const route = useRoute()
  const router = useRouter()
  const permissionStore = usePermissionStore()

  /** 桌面端侧边栏是否收起。 */
  const isCollapse = ref(false)
  /** 移动端抽屉菜单是否展开，仅在窄屏（≤720px）下使用。 */
  const mobileMenuOpen = ref(false)
  /** 当前角色可见的菜单树，来自权限 store。 */
  const menuList = computed(() => permissionStore.menuList)
  /** 当前是否学生 / 家长报告页，用于把返回目标指向学生列表。 */
  const studentReport = computed(() => route.name === 'ReportParent' || route.name === 'ReportStudent')
  /** 详情页对应的父级菜单路径，空串表示当前页是顶级页。 */
  const detailParent = computed(() => {
    if (studentReport.value) return '/student/list'
    if (route.name === 'ExamUpload' && route.query.from === 'ExamRecord') return '/exam/record'
    if (route.name === 'EduPlan') return '/edu/class'
    if (route.name === 'CourseRecord' && route.query.from === 'teacher-list') return '/teacher/list'
    return ''
  })
  /** 侧边栏高亮项：详情页高亮其父级菜单，其余用当前路径。 */
  const activeMenu = computed(() => detailParent.value || route.path)
  /** 浏览器历史里是否有上一页（无历史时返回按钮置灰）。 */
  const canGoBack = computed(() => Boolean(route.fullPath && router.options.history.state.back))
  /** 浏览器历史里是否有下一页（无前进记录时前进按钮置灰）。 */
  const canGoForward = computed(() => Boolean(route.fullPath && router.options.history.state.forward))
  /** 面包屑路径：首页 + 所属菜单分组 + 详情父级 / 当前页标题。 */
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

  /**
   * 切换导航展开状态：窄屏（≤720px）切换抽屉菜单，宽屏切换侧边栏收起。
   * 展开抽屉时顺带取消桌面端的收起状态，避免两种状态互相干扰。
   */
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
