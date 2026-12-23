import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { ROLE, usePermissionStore } from '@/stores/permission'
import { setLoginNotice } from '@/utils/loginNotice'

const routes: RouteRecordRaw[] = [
    // ==================== 登录页 ====================
    {
        path: '/login',
        component: () => import('@/views/login/index.vue'),
        meta: { requiresGuest: true },
    },

    // ==================== 机构自助注册页 ====================
    {
        path: '/register',
        name: 'Register',
        component: () => import('@/views/register/index.vue'),
        meta: { title: '机构注册' },
    },

    // ==================== 主布局（需要登录） ====================
    {
        path: '/',
        component: () => import('@/layout/index.vue'),
        redirect: () => localStorage.getItem('role')?.toUpperCase() === ROLE.STUDENT ? '/student/home' : '/dashboard',
        children: [
            ...['student', 'exam', 'edu', 'finance', 'system', 'settings'].map(path => ({
                path,
                component: () => import('@/views/NavigationGroup.vue'),
                meta: { navigationGroup: true, requiresAuth: true },
            })),

            // 控制台
            { path: 'student/home', name: 'StudentHome', component: () => import('@/views/student/Home.vue'), meta: { title: '学习首页', requiresAuth: true } },
            { path: 'dashboard', name: 'Dashboard', component: () => import('@/views/dashboard/index.vue'), meta: { title: '控制台', requiresAuth: true } },

            // 机构管理
            { path: 'tenant/cooperation', component: () => import('@/views/tenant/CooperationReview.vue'), meta: { title: '合作注册审核', requiresAuth: true, platformOnly: true } },
            { path: 'finance/cooperation', component: () => import('@/views/finance/Cooperation.vue'), meta: { title: '机构合作', requiresAuth: true } },
            { path: 'tenant-management', redirect: { name: 'Tenant' } },
            { path: 'tenant', name: 'Tenant', component: () => import('@/views/tenant/index.vue'), meta: { title: '机构管理', requiresAuth: true, platformOnly: true } },

            // 用户管理
            { path: 'user', name: 'User', component: () => import('@/views/system/user/index.vue'), meta: { title: '用户管理', requiresAuth: true, platformOnly: true } },

            // 角色管理
            { path: 'system/ai-runtime', component: () => import('@/views/system/AiRuntime.vue'), meta: { title: 'AI 运行设置', requiresAuth: true, platformOnly: true } },
            { path: 'permissions', component: () => import('@/views/system/role/Permissions.vue'), meta: { title: '功能权限', requiresAuth: true, platformOnly: true } },
            { path: 'role', name: 'Role', component: () => import('@/views/system/role/index.vue'), meta: { title: '角色管理', requiresAuth: true, platformOnly: true } },

            // 知识点管理
            { path: 'knowledge', name: 'Knowledge', component: () => import('@/views/knowledge/index.vue'), meta: { title: '知识点管理', requiresAuth: true, platformOnly: true } },

            // ==================== 试卷管理（exam） ====================
            { path: 'exam/assembly', name: 'ExamAssembly', component: () => import('@/views/exam/assembly/index.vue'), meta: { title: '智能组卷', requiresAuth: true } },
            { path: 'exam/question-bank', name: 'TeacherQuestionBank', component: () => import('@/views/exam/questionBank/index.vue'), meta: { title: '收藏题库', requiresAuth: true } },
            { path: 'exam/class-papers', name: 'StudentClassPapers', component: () => import('@/views/exam/ClassPapers.vue'), meta: { title: '班级试卷与练习', requiresAuth: true } },
            { path: 'exam/upload', name: 'ExamUpload', component: () => import('@/views/exam/Upload.vue'), meta: { title: '试卷上传', requiresAuth: true } },
            { path: 'scanner', name: 'Scanner', component: () => import('@/scanner/ScannerView.vue'), meta: { title: '拍照扫描', requiresAuth: true } },
            { path: 'exam/record', name: 'ExamRecord', component: () => import('@/views/exam/Record.vue'), meta: { title: '批改记录', requiresAuth: true } },
            { path: 'exam/correct', name: 'ExamCorrect', redirect: { name: 'ExamRecord' } },

            // ⭐ 新增：批改结果详情页（动态路由 :id）
            { path: 'exam/result', name: 'ExamResult', component: () => import('@/views/exam/Correct.vue'), meta: { title: '批改结果', requiresAuth: true } },

            // ==================== 教务管理 ====================
            { path: 'edu/class', name: 'EduClass', component: () => import('@/views/edu/Class.vue'), meta: { title: '班级课程', requiresAuth: true } },

            // 学生管理
            { path: 'student/list', name: 'StudentList', component: () => import('@/views/student/List.vue'), meta: { title: '学生列表', requiresAuth: true } },
            { path: 'student/class', name: 'StudentClass', component: () => import('@/views/student/Class.vue'), meta: { title: '班级管理', requiresAuth: true } },

            // 教师管理
            { path: 'teacher/list', name: 'TeacherList', component: () => import('@/views/teacher/List.vue'), meta: { title: '教师列表', requiresAuth: true } },
            { path: 'teacher/salary', name: 'TeacherSalary', component: () => import('@/views/teacher/Salary.vue'), meta: { title: '工资管理', requiresAuth: true } },

            // 学情分析
            { path: 'report/student', name: 'ReportStudent', component: () => import('@/views/report/WeeklyProfile.vue'), meta: { title: '学生侧写', requiresAuth: true } },
            { path: 'report/student-detail', redirect: { name: 'ReportStudent' } },
            { path: 'report/class', name: 'ReportClass', component: () => import('@/views/report/Class.vue'), meta: { title: '班级报告', requiresAuth: true } },
            { path: 'report/parent', name: 'ReportParent', component: () => import('@/views/report/Parent.vue'), meta: { title: '家长报告', requiresAuth: true } },
            { path: 'report/mine', name: 'ReportMine', component: () => import('@/views/report/WeeklyProfile.vue'), meta: { title: '我的学情报告', requiresAuth: true } },

            // 错题集
            { path: 'mistake', name: 'Mistake', component: () => import('@/views/report/PracticeHistory.vue'), meta: { title: '错题集', requiresAuth: true } },

            // 课程管理
            { path: 'course/mine', name: 'MyCourseSchedule', component: () => import('@/views/course/Mine.vue'), meta: { title: '我的课表', requiresAuth: true } },
            { path: 'course/schedule', name: 'CourseSchedule', component: () => import('@/views/course/Schedule.vue'), meta: { title: '排课管理', requiresAuth: true } },
            { path: 'course/record', name: 'CourseRecord', component: () => import('@/views/course/Records.vue'), meta: { title: '上课记录', requiresAuth: true } },

            // 收费管理
            { path: 'finance/fee', name: 'FinanceFee', component: () => import('@/views/finance/Fee.vue'), meta: { title: '收费标准', requiresAuth: true } },
            { path: 'finance/members', name: 'FinanceMembers', component: () => import('@/views/finance/Members.vue'), meta: { title: '成员会员', requiresAuth: true } },
            { path: 'finance/account', redirect: { name: 'FinanceFee' } },
            { path: 'finance/access', name: 'FinanceAccess', component: () => import('@/views/finance/Access.vue'), meta: { title: '充值与使用权限', requiresAuth: true } },
            { path: 'finance/ai-cost', component: () => import('@/views/finance/AiCost.vue'), meta: { title: 'AI 成本核算', requiresAuth: true, platformOnly: true } },
            { path: 'finance/record', name: 'FinanceRecord', component: () => import('@/views/finance/Record.vue'), meta: { title: '收费记录', requiresAuth: true } },

            // 机构设置
            { path: 'settings/info', name: 'SettingsInfo', component: () => import('@/views/settings/Info.vue'), meta: { title: '基本信息', requiresAuth: true } },
            { path: 'settings/package', name: 'SettingsPackage', component: () => import('@/views/settings/Package.vue'), meta: { title: '机构容量配置', requiresAuth: true, platformOnly: true } },

            // 复习任务（学生端）
            { path: 'review', name: 'Review', component: () => import('@/views/review/StudyPlan.vue'), meta: { title: '复习任务', requiresAuth: true } },

            { path: 'edu/class-record', name: 'EduClassRecord', component: () => import('@/views/edu/ClassRecord.vue'), meta: { title: '上课记录', requiresAuth: true } },
            { path: 'edu/plan', name: 'EduPlan', component: () => import('@/views/edu/Plan.vue'), meta: { title: '课程计划', requiresAuth: true } },
        ],
    },

    // ==================== 家长报告分享（免登录只读） ====================
    {
        path: '/report/access',
        name: 'ReportAccess',
        component: () => import('@/views/report/ReportAccess.vue'),
        meta: { title: '查看学习报告', public: true },
    },
    {
        path: '/report/share',
        name: 'ReportShare',
        component: () => import('@/views/report/SharedReport.vue'),
        meta: { title: '学习报告', public: true },
    },

    // ==================== 404 ====================
    {
        path: '/:pathMatch(.*)*',
        component: () => import('@/views/NotFound.vue'),
    },
]

const router = createRouter({
    history: createWebHistory(),
    routes,
})

// ==================== 路由守卫 ====================
const staff = [ROLE.SUPER_ADMIN, ROLE.ADMIN, ROLE.TENANT_ADMIN, 'INSTITUTION_ADMIN', ROLE.TEACHER]
const managers = staff.filter(role => role !== ROLE.TEACHER)
const directRoutes: Record<string, readonly string[]> = {
    '/edu/class-record': staff,
    '/edu/plan': staff,
    '/course/record': staff,
    '/course/schedule': managers,
    '/student/class': managers,
    '/report/class': managers,
    '/report/student': staff,
    '/report/parent': staff,
    '/exam/question-bank': [ROLE.TEACHER],
    '/exam/class-papers': [ROLE.STUDENT],
    '/exam/upload': [...staff, ROLE.STUDENT],
    '/exam/result': [...staff, ROLE.STUDENT],
    '/finance/cooperation': [ROLE.ADMIN, ROLE.TENANT_ADMIN, 'INSTITUTION_ADMIN'],
    '/finance/members': [ROLE.ADMIN, ROLE.TENANT_ADMIN, 'INSTITUTION_ADMIN'],
    '/finance/access': [...staff, ROLE.STUDENT],
}

const SESSION_KEYS = ['token', 'userId', 'userName', 'role', 'tenantId', 'tenantName', 'userType']

function clearSession() {
    SESSION_KEYS.forEach(key => localStorage.removeItem(key))
}

/** 401 或明确的登录失效提示才算会话过期，403 属于“已登录但越权”，不应清空会话 */
function isSessionExpired(error: unknown) {
    const status = (error as { response?: { status?: number } })?.response?.status
    if (status === 401) return true
    const message = error instanceof Error ? error.message : ''
    return message.includes('登录已失效') || message.includes('登录会话已失效')
}

router.beforeEach(async (to) => {
    const token = localStorage.getItem('token')
    const isLoggedIn = !!token

    if (to.meta.requiresAuth && !isLoggedIn) {
        return '/login'
    }

    if (to.meta.public) return true

    if (isLoggedIn) {
        const permissionStore = usePermissionStore()
        try { await permissionStore.load(token) }
        catch (error) {
            if (localStorage.getItem('token') !== token) return false
            // 登录失效：清空本地会话回登录页，避免停留在需要权限的空页面上
            if (isSessionExpired(error)) {
                clearSession()
                return { path: '/login', replace: true }
            }
            // 权限数据暂时取不到（网络或服务异常）时放行，由页面自行提示，不把用户锁进重定向
            return true
        }
        if (localStorage.getItem('token') !== token) return false
        const role = permissionStore.role
        // 学生端总开关关闭：清掉学生会话并回到登录页提示，避免停留在无法加载的页面上
        if (role === ROLE.STUDENT && !permissionStore.effective.studentAccessEnabled) {
            clearSession()
            setLoginNotice('学生端暂未开放使用')
            return to.path === '/login' ? true : { path: '/login', replace: true }
        }
        const menus = permissionStore.menuList
        const home = menus.flatMap(menu => menu.children ?? [menu])[0]?.path || '/finance/access'
        if (to.path === '/login' || (to.redirectedFrom?.path === '/' && to.path !== home)) return home
        if (to.meta.platformOnly && role !== ROLE.SUPER_ADMIN) return home
        if (to.meta.requiresAuth) {
            const inMenu = menus.some(menu => menu.path === to.path ||
                menu.children?.some(child => child.path === to.path))
            if ((to.name === 'ReportStudent' || to.name === 'ReportParent') && staff.includes(role)
                && !permissionStore.effective.hiddenPages.includes(to.path)
                && (typeof to.query.studentId !== 'string' || !/^[1-9]\d*$/.test(to.query.studentId))) {
                return { name: 'StudentList' }
            }
            if (to.name === 'CourseRecord' && role === ROLE.TEACHER
                && !permissionStore.effective.hiddenPages.includes('/course/record') && menus.some(menu => menu.path === '/course/mine')) {
                return { name: 'MyCourseSchedule', query: { tab: 'records' }, replace: true }
            }
            if (permissionStore.effective.hiddenPages.includes(to.path) || (!inMenu && !directRoutes[to.path]?.includes(role))) return home
        }
    }

    return true
})

export default router