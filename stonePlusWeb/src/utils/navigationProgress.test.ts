import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import NProgress from 'nprogress'

vi.mock('nprogress', () => ({
  default: {
    start: vi.fn(),
    done: vi.fn(),
    remove: vi.fn()
  }
}))

import {
  endNavigationProgress,
  resetNavigationProgress,
  startNavigationProgress,
  _navigationProgressInflight
} from './navigationProgress'

const startMock = vi.mocked(NProgress.start)
const doneMock = vi.mocked(NProgress.done)
const removeMock = vi.mocked(NProgress.remove)

describe('navigationProgress', () => {
  beforeEach(() => {
    startMock.mockClear()
    doneMock.mockClear()
    removeMock.mockClear()
    resetNavigationProgress()
  })

  afterEach(() => {
    resetNavigationProgress()
  })

  it('calls NProgress.start on first start, done when inflight returns to 0', () => {
    startNavigationProgress()
    expect(startMock).toHaveBeenCalledTimes(1)
    expect(_navigationProgressInflight()).toBe(1)

    endNavigationProgress()
    expect(doneMock).toHaveBeenCalledTimes(1)
    expect(_navigationProgressInflight()).toBe(0)
  })

  it('does not re-start while inflight > 0 but pairs done correctly', () => {
    startNavigationProgress()
    startNavigationProgress()
    expect(startMock).toHaveBeenCalledTimes(1)
    expect(_navigationProgressInflight()).toBe(2)

    endNavigationProgress()
    expect(doneMock).not.toHaveBeenCalled()
    expect(_navigationProgressInflight()).toBe(1)

    endNavigationProgress()
    expect(doneMock).toHaveBeenCalledTimes(1)
  })

  it('reset wipes inflight and calls NProgress.remove', () => {
    removeMock.mockClear()
    startNavigationProgress()
    startNavigationProgress()
    resetNavigationProgress()

    expect(_navigationProgressInflight()).toBe(0)
    expect(removeMock).toHaveBeenCalled()
  })

  it('ignores stray end calls when no start has been issued', () => {
    endNavigationProgress()
    expect(doneMock).not.toHaveBeenCalled()
    expect(_navigationProgressInflight()).toBe(0)
  })
})
