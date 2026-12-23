import { defineStore } from 'pinia'
import { currentPermissions, type EffectivePermissions } from '@/api/permissions'
import type { MenuItem } from '@/types/menu'

/**
 * 系统角色常量
 */
export const ROLE = {
    SUPER_ADMIN: 'SUPER_ADMIN',
    ADMIN: 'ADMIN',
    TENANT_ADMIN: 'TENANT_ADMIN',
    TEACHER: 'TEACHER',
    STUDENT: 'STUDENT',
} as const

/**
 * 各角色对应的完整菜单配置
 */
const institutionSettings: MenuItem = {
    path: '/settings',
    meta: { title: '机构设置', icon: 'Tools' },
    children: [{ path: '/settings/info', meta: { title: '基本信息', icon: 'InfoFilled' } }],
}

const menuConfig: Record<string, MenuItem[]> = {

    // ==================== 超级管理员（SaaS平台管理员） ====================
    [ROLE.SUPER_ADMIN]: [
        { path: '/dashboard', meta: { title: '控制台', icon: 'Monitor' } },
        {
            path: '/tenant-management',
            meta: { title: '机构管理', icon: 'OfficeBuilding' },
            children: [
                { path: '/tenant', meta: { title: '机构列表', icon: 'List' } },
                { path: '/tenant/cooperation', meta: { title: '合作注册审核', icon: 'OfficeBuilding' } },
                { path: '/settings/package', meta: { title: '机构容量配置', icon: 'Present' } },
            ],
        },
        {
            path: '/finance',
            meta: { title: '收费管理', icon: 'Wallet' },
            children: [
                { path: '/finance/fee', meta: { title: '收费标准', icon: 'SetUp' } },
                { path: '/finance/ai-cost', meta: { title: 'AI 成本核算', icon: 'DataAnalysis' } },
                { path: '/finance/record', meta: { title: '充值审核', icon: 'List' } },
                { path: '/finance/members', meta: { title: '成员会员', icon: 'User' } },
            ],
        },
        {
            path: '/edu',
            meta: { title: '教务管理', icon: 'School' },
            children: [
                { path: '/edu/class', meta: { title: '班级课程', icon: 'Grid' } },
                { path: '/report/class', meta: { title: '班级试卷报告', icon: 'DataAnalysis' } },
                { path: '/teacher/list', meta: { title: '教师列表', icon: 'User' } },
                { path: '/teacher/salary', meta: { title: '工资管理', icon: 'Money' } },
            ],
        },
        {
            path: '/student',
            meta: { title: '学生管理', icon: 'UserFilled' },
            children: [
                { path: '/student/list', meta: { title: '学生列表', icon: 'List' } },
                { path: '/exam/record', meta: { title: '批改记录', icon: 'List' } },
                { path: '/mistake', meta: { title: '错题集', icon: 'Edit' } },
            ],
        },
        {
            path: '/system',
            meta: { title: '系统管理', icon: 'Setting' },
            children: [
                { path: '/user', meta: { title: '用户管理', icon: 'User' } },
                { path: '/role', meta: { title: '角色管理', icon: 'UserFilled' } },
                { path: '/system/ai-runtime', meta: { title: 'AI 运行设置', icon: 'Setting' } },
                { path: '/permissions', meta: { title: '功能权限', icon: 'Setting' } },
                { path: '/knowledge', meta: { title: '知识点管理', icon: 'Notebook' } },
            ],
        },
        {
            path: '/exam',
            meta: { title: '试卷管理', icon: 'Document' },
            children: [
                { path: '/exam/upload', meta: { title: '试卷上传', icon: 'Upload' } },
            ],
        },
    ],

    // ==================== 机构管理员（校长/老板） ====================
    [ROLE.ADMIN]: [
        { path: '/dashboard', meta: { title: '控制台', icon: 'Monitor' } },

        // 试卷批改
        {
            path: '/exam',
            meta: { title: '试卷批改', icon: 'DocumentChecked' },
            children: [
                { path: '/exam/upload', meta: { title: '试卷上传', icon: 'Upload' } },
                { path: '/exam/record', meta: { title: '智能批改与记录', icon: 'MagicStick' } },
            ],
        },

        // 教务管理（教师 + 班级课程 + 工资 + 上课记录）
        {
            path: '/edu',
            meta: { title: '教务管理', icon: 'School' },
            children: [
                { path: '/teacher/list', meta: { title: '教师列表', icon: 'User' } },
                { path: '/edu/class', meta: { title: '班级课程', icon: 'Grid' } },
                { path: '/report/class', meta: { title: '班级试卷报告', icon: 'DataAnalysis' } },
                { path: '/teacher/salary', meta: { title: '工资管理', icon: 'Money' } },
            ],
        },

        // 学生管理（学生列表 + 报告）
        {
            path: '/student',
            meta: { title: '学生管理', icon: 'UserFilled' },
            children: [
                { path: '/student/list', meta: { title: '学生列表', icon: 'List' } },
                { path: '/mistake', meta: { title: '错题集', icon: 'Edit' } },
            ],
        },


        // 收费管理
        {
            path: '/finance',
            meta: { title: '收费管理', icon: 'Wallet' },
            children: [
                { path: '/finance/fee', meta: { title: '收费标准', icon: 'SetUp' } },
                { path: '/finance/record', meta: { title: '充值审核', icon: 'List' } },
                { path: '/finance/access', meta: { title: '机构充值与续费', icon: 'Wallet' } },
                { path: '/finance/members', meta: { title: '成员会员', icon: 'User' } },
            ],
        },

        institutionSettings,
    ],

    // ==================== 机构管理员（同上） ====================
    [ROLE.TENANT_ADMIN]: [
        { path: '/dashboard', meta: { title: '控制台', icon: 'Monitor' } },
        {
            path: '/exam',
            meta: { title: '试卷批改', icon: 'DocumentChecked' },
            children: [
                { path: '/exam/upload', meta: { title: '试卷上传', icon: 'Upload' } },
                { path: '/exam/record', meta: { title: '智能批改与记录', icon: 'MagicStick' } },
            ],
        },
        {
            path: '/edu',
            meta: { title: '教务管理', icon: 'School' },
            children: [
                { path: '/teacher/list', meta: { title: '教师列表', icon: 'User' } },
                { path: '/edu/class', meta: { title: '班级课程', icon: 'Grid' } },
                { path: '/report/class', meta: { title: '班级试卷报告', icon: 'DataAnalysis' } },
                { path: '/teacher/salary', meta: { title: '工资管理', icon: 'Money' } },
            ],
        },
        {
            path: '/student',
            meta: { title: '学生管理', icon: 'UserFilled' },
            children: [
                { path: '/student/list', meta: { title: '学生列表', icon: 'List' } },
                { path: '/mistake', meta: { title: '错题集', icon: 'Edit' } },
            ],
        },

        {
            path: '/finance',
            meta: { title: '收费管理', icon: 'Wallet' },
            children: [
                { path: '/finance/fee', meta: { title: '收费标准', icon: 'SetUp' } },
                { path: '/finance/record', meta: { title: '充值审核', icon: 'List' } },
                { path: '/finance/access', meta: { title: '机构充值与续费', icon: 'Wallet' } },
                { path: '/finance/members', meta: { title: '成员会员', icon: 'User' } },
            ],
        },
        institutionSettings,
    ],

    // ==================== 教师 ====================
    [ROLE.TEACHER]: [
        { path: '/course/mine', meta: { title: '我的课表', icon: 'Calendar' } },
        { path: '/finance/access', meta: { title: '充值与使用权限', icon: 'Wallet' } },
        { path: '/dashboard', meta: { title: '控制台', icon: 'Monitor' } },
        { path: '/exam/assembly', meta: { title: '智能组卷', icon: 'Document' } },
        { path: '/exam/question-bank', meta: { title: '收藏题库', icon: 'Star' } },
        { path: '/exam/record', meta: { title: '智能批改与记录', icon: 'MagicStick' } },
        { path: '/edu/class', meta: { title: '我的班级', icon: 'Grid' } },
        { path: '/student/list', meta: { title: '我的学生', icon: 'User' } },
        { path: '/mistake', meta: { title: '错题辅导', icon: 'Edit' } },
    ],

    // ==================== 学生 ====================
    [ROLE.STUDENT]: [
        { path: '/student/home', meta: { title: '学习首页', icon: 'HomeFilled' } },
        { path: '/course/mine', meta: { title: '我的课表', icon: 'Calendar' } },
        { path: '/exam/record', meta: { title: '智能批改', icon: 'MagicStick' } },
        { path: '/mistake', meta: { title: '错题集', icon: 'Edit' } },
        { path: '/review', meta: { title: '复习任务', icon: 'Timer' } },
        { path: '/report/mine', meta: { title: '我的学情报告', icon: 'UserFilled' } },
        { path: '/finance/access', meta: { title: '充值权限', icon: 'Wallet' } },
    ],
}

export function menusForRole(role: string | null): MenuItem[] {
    const code = role?.toUpperCase() || ''
    return menuConfig[code === 'INSTITUTION_ADMIN' ? ROLE.ADMIN : code] || []
}

const initialPermissions = (): EffectivePermissions => ({ hiddenPages: [], readOnlyPages: [], publishNotices: false, similarExercise: false, similarExerciseVisible: false, packageRequiredFeatures: [], studentAccessEnabled: true })

interface PermissionState {
    role: string
    checkedToken: string
    effective: EffectivePermissions
    loadedAt: number
}

export const usePermissionStore = defineStore('permission', {
    state: (): PermissionState => ({ role: '', checkedToken: '', loadedAt: 0, effective: initialPermissions() }),
    getters: {
        menuList(state): MenuItem[] {
            const hidden = new Set(state.effective.hiddenPages)
            return menusForRole(state.role).flatMap(menu => {
                if (state.role === ROLE.STUDENT && menu.path === '/exam/record' && hidden.has(menu.path)
                    && !hidden.has('/exam/upload') && !state.effective.readOnlyPages.includes('/exam/upload')) {
                    return [{ ...menu, path: '/exam/upload' }]
                }
                if (hidden.has(menu.path)) return []
                if (!menu.children) return [menu]
                const mergeExam = menu.path === '/exam' && ['ADMIN', 'TENANT_ADMIN', 'INSTITUTION_ADMIN'].includes(state.role)
                    && !hidden.has('/exam/record')
                const children = menu.children.filter(child => !hidden.has(child.path) && !(mergeExam && child.path === '/exam/upload'))
                return children.length ? [{ ...menu, children }] : []
            })
        },
    },
    actions: {
        async load(token: string) {
            if (this.checkedToken === token && Date.now() - this.loadedAt < 15000) return
            if (this.checkedToken !== token) this.resetMenus()
            const { data } = await currentPermissions()
            if (localStorage.getItem('token') !== token) return
            const role = data.role?.trim().toUpperCase() ?? ''
            if (!menusForRole(role).length) throw new Error('账号角色不可用')
            this.role = data.role ?? role
            localStorage.setItem('role', this.role)
            localStorage.setItem('role', role)
            this.effective = data
            this.checkedToken = token
            this.loadedAt = Date.now()
        },
        resetMenus() {
            this.role = ''
            this.checkedToken = ''
            this.loadedAt = 0
            this.effective = initialPermissions()
        },
    },
})
