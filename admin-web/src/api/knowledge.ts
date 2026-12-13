// src/api/knowledge.ts
import request from '@/utils/request'

export interface KnowledgeNode {
    id: number | string
    name: string
    parentId?: number | string | null
    subject: string
    curriculumSection?: string
    grade?: string
    level?: number
    children?: KnowledgeNode[]
}

/**
 * 获取知识点树（支持学科、年级、名称模糊查询）
 * @param subject 学科（必填）
 * @param grade 年级（可选）
 * @param keyword 知识点名称关键词（可选）
 */
export function getTree(subject: string, grade?: string, keyword?: string) {
    return request<unknown, { data: KnowledgeNode[] }>({
        url: '/api/knowledge/tree',
        method: 'get',
        params: { subject, grade, keyword }
    })
}

export interface DirectoryNode {
    id: string
    parentId: string
    name: string
    grade?: string
    sortOrder: number
    knowledgeId?: string
}

export interface DirectoryEntry {
    name: string
    grade?: string
    knowledgeId?: string
    children: DirectoryEntry[]
}

export interface DirectorySnapshot {
    nodes: DirectoryNode[]
    unassigned: DirectoryNode[]
    initialized: boolean
}

export function knowledgeDirectory(subject: string) {
    return request<unknown, { data: DirectorySnapshot }>({ url: '/api/knowledge/directory', params: { subject } })
}

export function updateKnowledgeDirectory(subject: string, operation: 'initialize' | 'save' | 'delete',
    data?: DirectoryEntry[] | Partial<DirectoryNode> & { createKnowledge?: boolean }, id?: string) {
    return request<unknown, { data: DirectorySnapshot }>({
        url: `/api/knowledge/directory/${operation}`, method: 'post', params: { subject, id }, data
    })
}
