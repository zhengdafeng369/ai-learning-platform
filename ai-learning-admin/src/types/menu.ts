/**
 * 菜单项类型
 */
export interface MenuItem {
    /** 路由路径 */
    path: string
    /** 菜单元数据 */
    meta: {
        /** 菜单标题 */
        title: string
        /** Element Plus 图标名称 */
        icon: string
    }
    /** 子菜单 */
    children?: MenuItem[]
}