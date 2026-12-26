/**
 * timer Pinia Store 单元测试
 *
 * 使用 Vitest 假定时器精确控制时间流逝，覆盖正计时、倒计时、
 * 番茄钟阶段循环、进度计算以及运行中切换模式等核心逻辑。
 */
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'

// Mock Element Plus 弹窗/通知组件，避免纯逻辑单测依赖 DOM
vi.mock('element-plus', () => ({
  ElNotification: vi.fn(),
  ElMessageBox: {
    confirm: vi.fn()
  },
  ElMessage: {
    error: vi.fn()
  }
}))

// Mock 偏好接口，隔离网络客户端与 localStorage 依赖
vi.mock('@/api/preferences', () => ({
  fetchPreferences: vi.fn(),
  updatePreferences: vi.fn(),
  resetPreferences: vi.fn()
}))

import { ElNotification, ElMessageBox } from 'element-plus'
import { useTimerStore } from '@/stores/timer'
import { usePreferenceStore } from '@/stores/preferences'

describe('useTimerStore', () => {
  let store

  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2026-06-01T10:00:00.000Z'))
    setActivePinia(createPinia())
    vi.clearAllMocks()
    store = useTimerStore()
  })

  afterEach(() => {
    store.reset()
    vi.useRealTimers()
  })

  it('初始状态应为未运行的正计时模式', () => {
    expect(store.mode).toBe('focus')
    expect(store.displayMode).toBe('focus')
    expect(store.isRunning).toBe(false)
    expect(store.elapsedSeconds).toBe(0)
    expect(store.targetSeconds).toBe(25 * 60)
    expect(store.displayTime).toBe('00:00:00')
    expect(store.progress).toBe(0)
  })

  it('正计时应按真实流逝秒数递增、格式化小时进位并按一小时循环进度', async () => {
    await store.start()
    expect(store.isRunning).toBe(true)

    // 重复调用 start 应保持幂等
    await store.start()

    vi.advanceTimersByTime(3665 * 1000)
    expect(store.elapsedSeconds).toBe(3665)
    expect(store.displayTime).toBe('01:01:05')
    expect(store.progress).toBeCloseTo(65 / 3600, 5)

    store.pause()
    expect(store.isRunning).toBe(false)

    vi.advanceTimersByTime(5000)
    expect(store.elapsedSeconds).toBe(3665)
  })

  it('倒计时归零时应触发通知与回调，并自动重置后继续运行', async () => {
    const onComplete = vi.fn()
    store.setMode('countdown')
    store.setTarget(10)
    store.onComplete(onComplete)

    await store.start()
    vi.advanceTimersByTime(4000)
    expect(store.elapsedSeconds).toBe(6)
    expect(store.displayTime).toBe('00:00:06')
    expect(store.progress).toBeCloseTo(0.6, 5)

    // 再推进 6 秒触发归零完成逻辑
    vi.advanceTimersByTime(6000)
    expect(onComplete).toHaveBeenCalledTimes(1)
    expect(ElNotification).toHaveBeenCalledTimes(1)
    expect(ElNotification).toHaveBeenCalledWith(
      expect.objectContaining({ title: '倒计时结束', type: 'success' })
    )
    // 完成后自动重置为 targetSeconds 并继续计时
    expect(store.isRunning).toBe(true)
    expect(store.elapsedSeconds).toBe(10)

    vi.advanceTimersByTime(2000)
    expect(store.elapsedSeconds).toBe(8)
  })

  it('番茄钟应在工作与休息阶段之间自动切换并累加完成轮数', async () => {
    const prefStore = usePreferenceStore()
    prefStore.preferences.pomodoroWorkMinutes = 1
    prefStore.preferences.pomodoroBreakMinutes = 1

    const onComplete = vi.fn()
    store.setMode('pomodoro')
    store.onComplete(onComplete)

    expect(store.pomodoroPhase).toBe('work')
    expect(store.targetSeconds).toBe(60)
    expect(store.elapsedSeconds).toBe(60)

    await store.start()

    // 工作阶段结束 → 切入休息阶段且轮数 +1
    vi.advanceTimersByTime(60 * 1000)
    expect(store.pomodoroCount).toBe(1)
    expect(store.pomodoroPhase).toBe('break')
    expect(store.elapsedSeconds).toBe(60)
    expect(onComplete).toHaveBeenCalledTimes(1)
    expect(ElNotification).toHaveBeenLastCalledWith(
      expect.objectContaining({ title: '工作结束', type: 'success' })
    )

    // 休息阶段结束 → 切回工作阶段且轮数保持不变
    vi.advanceTimersByTime(60 * 1000)
    expect(store.pomodoroCount).toBe(1)
    expect(store.pomodoroPhase).toBe('work')
    expect(store.elapsedSeconds).toBe(60)
    expect(onComplete).toHaveBeenCalledTimes(2)
    expect(ElNotification).toHaveBeenLastCalledWith(
      expect.objectContaining({ title: '休息结束', type: 'info' })
    )

    // reset 应恢复初始阶段与轮数
    store.reset()
    expect(store.isRunning).toBe(false)
    expect(store.pomodoroPhase).toBe('work')
    expect(store.pomodoroCount).toBe(0)
  })

  it('运行中切换显示模式不应中断当前计时，暂停时才保存并切换', async () => {
    const onComplete = vi.fn()
    store.onComplete(onComplete)

    await store.start()
    vi.advanceTimersByTime(5000)

    store.setMode('countdown')
    expect(store.mode).toBe('focus')
    expect(store.displayMode).toBe('countdown')
    expect(store.isRunning).toBe(true)

    vi.advanceTimersByTime(3000)
    expect(store.elapsedSeconds).toBe(8)

    store.pause()
    expect(onComplete).toHaveBeenCalledTimes(1)
    expect(store.mode).toBe('countdown')
    expect(store.isRunning).toBe(false)
    expect(store.elapsedSeconds).toBe(store.targetSeconds)
  })

  it('运行中确认切换模式后应停止旧模式并启动新模式', async () => {
    ElMessageBox.confirm.mockResolvedValueOnce('confirm')
    await store.start()
    vi.advanceTimersByTime(3000)

    store.setMode('pomodoro')
    await store.start()

    expect(ElMessageBox.confirm).toHaveBeenCalledTimes(1)
    expect(store.mode).toBe('pomodoro')
    expect(store.isRunning).toBe(true)
    expect(store.elapsedSeconds).toBe(25 * 60)
  })

  it('运行中取消切换模式应恢复 displayMode 且保持原计时运行', async () => {
    ElMessageBox.confirm.mockRejectedValueOnce('cancel')
    await store.start()
    vi.advanceTimersByTime(3000)

    store.setMode('countdown')
    await store.start()

    expect(ElMessageBox.confirm).toHaveBeenCalledTimes(1)
    expect(store.mode).toBe('focus')
    expect(store.displayMode).toBe('focus')
    expect(store.isRunning).toBe(true)

    vi.advanceTimersByTime(2000)
    expect(store.elapsedSeconds).toBe(5)
  })

  it('目标秒数为 0 时倒计时进度应返回 0 防止除零', () => {
    store.setMode('countdown')
    store.setTarget(0)
    expect(store.progress).toBe(0)
  })
})
