import { defineStore } from 'pinia'
import type { ProcessBatchOp, ProcessManagedVO } from '@/api/process'
import { PROCESS_BATCH_MAX_ITEMS, PROCESS_BATCH_OP_META, isBatchCandidate } from '@/constants/processBatch'

/**
 * 服务批量操作已选集合 store (2026-10-27).
 *
 * <p>
 * 为什么进 Pinia: 批量模式的勾选要<b>跨页保持</b> — 分页/改筛选后已选集合不变,
 * 表格每页只渲染当前页行, 勾选状态必须活在表格数据源之外.
 * 放组件 ref 会被 v-loading/重渲染打乱, store 一份状态表格 / 抽屉 / 底栏三处共享.
 *
 * <p>
 * 已选时保存<b>行快照</b> (name/状态/主机/账号/标签) — 已选抽屉跨页展示
 * 不能依赖"当前页恰好包含该行"; 切换操作时按新操作的候选矩阵
 * (constants/processBatch, 与后端冻结矩阵一致) 静默裁剪, 从源头杜绝
 * "已选集合里混进不支持的状态".
 */
export interface ProcessBatchSnapshot {
  id: string
  name: string
  businessState: string
  hostId?: string
  accountId?: string
  /** 勾选瞬间快照 (2026-11-13 起 VO 直带): 抽屉展示用, 不再查字典回填 */
  hostIp?: string
  username?: string
  /** 快照 tag: 勾选瞬间取值, 仅供抽屉展示 */
  matchPatterns?: readonly string[] | null
  labelIds: string[]
}

export const useProcessBatchStore = defineStore('processBatch', {
  state: () => ({
    /** 当前操作 (null = 未选操作, 操作条提示先选); batchMode 本体在视图层 (刷新即退出) */
    currentOp: null as ProcessBatchOp | null,
    /** 已选集合: id → 行快照 (对象天然去重) */
    selections: {} as Record<string, ProcessBatchSnapshot>
  }),

  getters: {
    selectedIds: (s) => Object.keys(s.selections),
    selectedList: (s) => Object.values(s.selections),
    count: (s) => Object.keys(s.selections).length,
    /** 涉及主机数 (确认弹窗"影响面"用; 主机已删的快照不算) */
    hostCount: (s) =>
      new Set(
        Object.values(s.selections)
          .map((x) => x.hostId)
          .filter(Boolean)
      ).size,
    /** 达到单批上限 (后端 batch-max-items; 前端提前截断防整单 400) */
    atLimit(): boolean {
      return this.count >= PROCESS_BATCH_MAX_ITEMS
    }
  },

  actions: {
    /** 进入批量模式: 清空上次残留 (batchMode ref 在视图层, 两者总是成对调用) */
    enterBatchMode() {
      this.currentOp = null
      this.selections = {}
    },

    /** 退出批量模式: 同 enterBatchMode (防下次进入看到陈旧勾选) */
    exitBatchMode() {
      this.currentOp = null
      this.selections = {}
    },

    /**
     * 选中操作; 已选集合按新操作候选矩阵裁剪
     * (如从"批量重启"切到"批量停止", 非 ACTIVE 的已选行被移出).
     */
    setOp(op: ProcessBatchOp | null) {
      this.currentOp = op
      if (!op) return
      for (const id of Object.keys(this.selections)) {
        const snap = this.selections[id]
        if (!isBatchCandidate(op, snap)) {
          delete this.selections[id]
        }
      }
    },

    /** 勾选一行 (调用方保证该行是当前操作候选 — 候选外的行 checkbox 已禁用) */
    check(row: ProcessManagedVO) {
      if (!this.currentOp || this.atLimit) return
      const id = row.id as string
      if (this.selections[id]) return
      this.selections[id] = {
        id,
        name: row.name,
        businessState: row.businessState,
        hostId: row.hostId,
        accountId: row.accountId,
        hostIp: row.hostIp,
        username: row.username,
        matchPatterns: row.matchPatterns,
        labelIds: [...(row.labelIds ?? [])]
      }
    },

    /**
     * 批量勾选 (全选本页 / 全选筛选结果共用入口): 逐行走当前操作候选门
     * (状态 + bind/start 的特征要求) + 单批上限截断, 已选行跳过不重复计.
     * 返回计数供 toast 分型展示 — 上限截断后调用方用 atLimit 提示.
     */
    checkMany(rows: readonly ProcessManagedVO[]): {
      added: number
      skippedState: number
      skippedPatterns: number
    } {
      let added = 0
      let skippedState = 0
      let skippedPatterns = 0
      for (const row of rows) {
        if (!this.currentOp) break
        const id = row.id as string
        if (this.selections[id]) continue
        const meta = PROCESS_BATCH_OP_META[this.currentOp]
        if (!meta.candidateStates.includes(row.businessState)) {
          skippedState++
          continue
        }
        if (meta.requirePatterns
          && !(row.matchPatterns && row.matchPatterns.length > 0)) {
          skippedPatterns++
          continue
        }
        if (this.count >= PROCESS_BATCH_MAX_ITEMS) break
        this.check(row)
        added++
      }
      return { added, skippedState, skippedPatterns }
    },

    uncheck(id: string) {
      delete this.selections[id]
    },

    /** 勾选/取消 (表格 checkbox 入口) */
    toggle(row: ProcessManagedVO) {
      const id = row.id as string
      if (this.selections[id]) this.uncheck(id)
      else this.check(row)
    },

    /** 是否已勾选 (表格 checkbox 回显) */
    isChecked(id: string): boolean {
      return !!this.selections[id]
    },

    clear() {
      this.selections = {}
    }
  }
})
