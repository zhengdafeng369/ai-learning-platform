import { beforeEach, describe, expect, it } from 'vitest'
import { setLoginNotice, takeLoginNotice } from './loginNotice'

describe('登录页退出原因', () => {
    beforeEach(() => sessionStorage.clear())

    it('写入后只展示一次，第二次取为空', () => {
        setLoginNotice('超过 30 分钟未操作，已自动退出登录')
        expect(takeLoginNotice()).toBe('超过 30 分钟未操作，已自动退出登录')
        expect(takeLoginNotice()).toBe('')
    })

    it('没有记录时返回空字符串', () => {
        expect(takeLoginNotice()).toBe('')
    })
})
