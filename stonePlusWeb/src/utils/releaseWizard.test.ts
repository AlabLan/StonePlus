import { describe, expect, it } from 'vitest'

import type { ReleaseItemVO, ReleasePreviewItem } from '@/api/release'
import {
  buildCreateConfirmMessage,
  buildFileConfirms,
  buildPlacementSpec,
  buildStageChain,
  buildUnitBatches,
  classifyPreviewItem,
  computePhaseProgress,
  describeRollingInterval,
  dirOfInstance,
  fileConfirmKey,
  fnmatch,
  joinDeployPath,
  matchNames,
  parseStageStates,
  relDirLabel,
  revalidateConfirms,
  step3BlockCounts,
  step3BlockReasons,
  suggestPattern,
  validatePlacementDraft,
  validateRollingInterval
} from '@/utils/releaseWizard'

/** 构造试算行 (嵌套类型用断言绕过可选性, 测的是归类逻辑本身) */
function previewItem(patches: Record<string, unknown> = {}): ReleasePreviewItem {
  return {
    processId: 'p1',
    processName: 'app-1',
    ip: '10.0.0.1',
    deployPath: '/data/app',
    clusterNames: [],
    resolved: { files: [], allResolved: true, anyMultiHit: false },
    ...patches
  } as unknown as ReleasePreviewItem
}

function resolvedFile(fileName: string, patch: Record<string, unknown> = {}) {
  return {
    artifactFile: fileName,
    targetDir: '/data/app/lib',
    targetDirSource: 'EXPLICIT',
    hitFiles: [],
    multiHit: false,
    coExistWarn: [],
    fromVersionCheck: 'NO_BASELINE',
    unresolvedReason: null,
    ...patch
  }
}

// ============== suggestPattern (UI 输入便利, 与后端判定规则刻意不一致) ==============

describe('suggestPattern', () => {
  it('连字符版本段 → 剥版本换通配', () => {
    expect(suggestPattern('app-1123.2.0.jar')).toBe('app-*.jar')
    expect(suggestPattern('log4j-core-2.18.0.jar')).toBe('log4j-core-*.jar')
  })

  it('点号版本段 → 点号通配', () => {
    expect(suggestPattern('app.1023.1.0.jar')).toBe('app.*.jar')
  })

  it('无版本段 / 防剥空 / 空白 → null', () => {
    expect(suggestPattern('app.jar')).toBeNull()
    expect(suggestPattern('1123.2.0.jar')).toBeNull()
    expect(suggestPattern('app-')).toBeNull()
    expect(suggestPattern('')).toBeNull()
    expect(suggestPattern(null)).toBeNull()
  })
})

describe('本地 fnmatch / 路径拼接', () => {
  it('* 任意串 / ? 单字符, 纯文件名匹配', () => {
    expect(fnmatch('app-2.4.0.jar', 'app-*.jar')).toBe(true)
    expect(fnmatch('app-2.4.0.war', 'app-*.jar')).toBe(false)
    expect(fnmatch('app-1.jar', 'app-?.jar')).toBe(true)
    expect(fnmatch('app-12.jar', 'app-?.jar')).toBe(false)
    expect(fnmatch('a.b.jar', 'a.b.jar')).toBe(true)
  })

  it('含 / 的 pattern 不匹配 (后端只匹配文件名层)', () => {
    expect(fnmatch('lib/a.jar', 'lib/*')).toBe(false)
    expect(fnmatch('a.jar', '')).toBe(false)
  })

  it('matchNames 命中去重保序', () => {
    expect(matchNames(['a-1.jar', 'b-1.jar', 'a-2.jar'], ['a-*.jar', 'a-1.jar'])).toEqual([
      'a-1.jar',
      'a-2.jar'
    ])
  })

  it('相对路径拼 deploy_path; 整条 . 与绝对路径各自语义', () => {
    expect(joinDeployPath('/data/app', 'WEB-INF/lib')).toBe('/data/app/WEB-INF/lib')
    expect(joinDeployPath('/data/app/', 'lib')).toBe('/data/app/lib')
    expect(joinDeployPath('/data/app', '.')).toBe('/data/app')
    expect(joinDeployPath('/data/app', '/opt/lib')).toBe('/opt/lib')
  })
})

describe('逐实例生效目录与侦察位置展示', () => {
  it('dirOfInstance: 覆盖优先, 空覆盖回退全局, 全空 = 根', () => {
    expect(dirOfInstance('lib', 'webapp/WEB-INF')).toBe('webapp/WEB-INF')
    expect(dirOfInstance('lib', '  ')).toBe('lib')
    expect(dirOfInstance('lib')).toBe('lib')
    expect(dirOfInstance('', null)).toBe('.')
  })

  it('relDirLabel: 部署根 = ".", 子目录剥前缀, 部署外原样', () => {
    expect(relDirLabel('/data/app/lib/app-1.0.jar', '/data/app')).toBe('lib')
    expect(relDirLabel('/data/app/app-1.0.jar', '/data/app')).toBe('.')
    expect(relDirLabel('/data/app/app-1.0.jar', '/data/app/')).toBe('.')
    expect(relDirLabel('/opt/other/app-1.0.jar', '/data/app')).toBe('/opt/other')
    expect(relDirLabel('/data/app/app-1.0.jar', '')).toBe('.')
  })
})

describe('逐文件落位计划 v2 (单值 targetDir)', () => {
  const draft = {
    targetDir: 'WEB-INF/lib',
    files: [
      { artifactFile: 'app-2.4.0.jar', targetDir: 'WEB-INF/lib', patterns: ['app-*.jar'], confirmedFiles: ['app-1.0.jar'] }
    ]
  }

  it('下发形状 = {targetDir, files}; 无顶层 fileName/action', () => {
    expect(buildPlacementSpec(draft)).toEqual({
      targetDir: 'WEB-INF/lib',
      files: [
        {
          artifactFile: 'app-2.4.0.jar',
          targetDir: 'WEB-INF/lib',
          patterns: ['app-*.jar'],
          confirmedFiles: ['app-1.0.jar']
        }
      ]
    })
    expect(buildPlacementSpec({ targetDir: '  ', files: [] }).targetDir).toBeUndefined()
    expect(
      buildPlacementSpec({ targetDir: 'lib', files: [{ artifactFile: 'a.jar' }] }).files[0]
    ).toEqual({ artifactFile: 'a.jar', targetDir: undefined, patterns: undefined, confirmedFiles: undefined })
  })

  it('单值校验: 未填目录 / .. / 双斜杠 / pattern 裸 * 与绝对路径', () => {
    expect(validatePlacementDraft(draft)).toEqual([])
    expect(validatePlacementDraft({ targetDir: '', files: [] })).toContain('请先填写落位目录')
    expect(validatePlacementDraft({ targetDir: 'a/../b', files: [] }).length).toBeGreaterThan(0)
    expect(validatePlacementDraft({ targetDir: 'a//b', files: [] }).length).toBeGreaterThan(0)
    expect(
      validatePlacementDraft({ targetDir: '.', files: [{ artifactFile: 'a.jar', patterns: ['*'] }] })[0]
    ).toContain('裸 *')
    expect(
      validatePlacementDraft({ targetDir: '.', files: [{ artifactFile: 'a.jar', patterns: ['/opt/*'] }] }).length
    ).toBeGreaterThan(0)
    expect(
      validatePlacementDraft({ targetDir: 'lib', files: [{ artifactFile: 'a.jar', targetDir: './lib' }] }).length
    ).toBeGreaterThan(0)
  })

  it('逐实例确认按 artifactFile 展开; 空确认不下发清单', () => {
    expect(buildFileConfirms(['a.jar', 'b.jar'], { 'a.jar': ['old.jar'] })).toEqual([
      { fileName: 'a.jar', confirmedFiles: ['old.jar'] },
      { fileName: 'b.jar', confirmedFiles: undefined }
    ])
  })
})

describe('门控三项 (§2.3; 纯新增不进阻断)', () => {
  const key = (pid: string, file: string) => fileConfirmKey(pid, file)

  it('三项独立计数: 目录不存在单列, 不重复进未解析', () => {
    const items = [
      // 目录不存在 (probe FULL 才有 dir)
      { processId: 'p1', dir: { exists: false }, resolved: { allResolved: false, files: [] } },
      // 未解析 (读不了 / unresolvedReason)
      { processId: 'p2', dir: { exists: true }, resolved: { allResolved: false, files: [resolvedFile('a.jar', { unresolvedReason: '落位目录无法读取' })] } },
      // 多命中未确认 2 处
      { processId: 'p3', dir: { exists: true }, resolved: { allResolved: true, files: [resolvedFile('a.jar', { multiHit: true }), resolvedFile('b.jar', { multiHit: true })] } },
      // 多命中已确认
      { processId: 'p4', dir: { exists: true }, resolved: { allResolved: true, files: [resolvedFile('a.jar', { multiHit: true })] } },
      // 纯新增 (零命中) — 不进门控
      { processId: 'p5', dir: { exists: true }, resolved: { allResolved: true, files: [resolvedFile('a.jar')] } }
    ]
    const counts = step3BlockCounts(items as never, new Set([key('p4', 'a.jar')]))
    expect(counts).toEqual({ dirMissing: 1, unresolved: 1, multiHitUnconfirmed: 2 })
    expect(step3BlockReasons(counts)).toEqual([
      '1 个实例的落位目录不存在，请修正位置后重新探测',
      '1 项无法确认落位，请重新探测',
      '2 处匹配到多个文件，请勾选本次要替换的'
    ])
  })

  it('全干净 → 空文案; 无 dir 回显的未解析行进 unresolved', () => {
    const clean = [{ processId: 'p1', resolved: { allResolved: true, files: [] } }]
    expect(step3BlockReasons(step3BlockCounts(clean as never, new Set()))).toEqual([])
    const noDir = [{ processId: 'p1', resolved: { allResolved: false, files: [] } }]
    expect(step3BlockCounts(noDir as never, new Set()).unresolved).toBe(1)
  })
})

describe('revalidateConfirms (探测后只清失效勾选, §2.2④)', () => {
  const row = (pid: string, files: Record<string, unknown>[]) => ({
    processId: pid,
    resolved: { allResolved: true, files }
  })

  it('旧勾选是新命中集合子集 → 保留', () => {
    const items = [row('p1', [resolvedFile('a.jar', { multiHit: true, hitFiles: [{ name: 'old-1.jar' }, { name: 'old-2.jar' }] })])]
    const r = revalidateConfirms(items as never, new Map([[fileConfirmKey('p1', 'a.jar'), ['old-2.jar', 'old-1.jar']]]))
    expect(r.invalidated).toBe(0)
    expect(r.confirms.get(fileConfirmKey('p1', 'a.jar'))).toEqual(['old-2.jar', 'old-1.jar'])
  })

  it('命中集合变了 / 文件消失 / 不再多命中 → 清键并计失效数', () => {
    const items = [
      row('p1', [resolvedFile('a.jar', { multiHit: true, hitFiles: [{ name: 'old-1.jar' }, { name: 'old-3.jar' }] })]),
      row('p2', [resolvedFile('b.jar', { multiHit: false, hitFiles: [{ name: 'old-1.jar' }] })])
    ]
    const r = revalidateConfirms(items as never, new Map([
      [fileConfirmKey('p1', 'a.jar'), ['old-1.jar', 'old-2.jar']], // old-2 消失 → 清
      [fileConfirmKey('p2', 'b.jar'), ['old-1.jar']], // 不再多命中 → 清
      [fileConfirmKey('p9', 'x.jar'), ['gone.jar']] // 行不在范围 → 清
    ]))
    expect(r.invalidated).toBe(3)
    expect(r.confirms.size).toBe(0)
  })

  it('改一个文件的特征不连累其它已勾好的文件', () => {
    const items = [row('p1', [
      resolvedFile('a.jar', { multiHit: true, hitFiles: [{ name: 'old-1.jar' }, { name: 'old-2.jar' }] }),
      resolvedFile('b.jar', { multiHit: true, hitFiles: [{ name: 'lib-1.jar' }, { name: 'lib-2.jar' }] })
    ])]
    const r = revalidateConfirms(items as never, new Map([
      [fileConfirmKey('p1', 'a.jar'), ['old-9.jar']], // 失效
      [fileConfirmKey('p1', 'b.jar'), ['lib-2.jar']] // 保留
    ]))
    expect(r.invalidated).toBe(1)
    expect([...r.confirms.keys()]).toEqual([fileConfirmKey('p1', 'b.jar')])
  })
})

describe('发布单元自动分批', () => {
  const instances = [
    { processId: 'p1', clusterIds: ['c1'], clusterNames: ['集群A'] },
    { processId: 'p2', clusterIds: ['c1'], clusterNames: ['集群A'] },
    { processId: 'p3', clusterIds: ['c2'], clusterNames: ['集群B'] },
    { processId: 'p4', clusterIds: [], clusterNames: [] }
  ]

  it('批 = 集群, 未分组收留末批 (无闸门)', () => {
    expect(buildUnitBatches(instances)).toEqual([
      { clusterId: 'c1', name: '集群A', processIds: ['p1', 'p2'] },
      { clusterId: 'c2', name: '集群B', processIds: ['p3'] },
      { clusterId: '', name: '未分组', processIds: ['p4'] }
    ])
  })
})

describe('试算四分组 (逐文件归因)', () => {
  const key = fileConfirmKey('p1', 'a.jar')

  it('未解析优先 (含 targetDirSource=NONE)', () => {
    const item = previewItem({
      resolved: {
        files: [resolvedFile('a.jar', { multiHit: true, fromVersionCheck: 'DRIFT' })],
        allResolved: false,
        anyMultiHit: true
      }
    })
    expect(classifyPreviewItem(item, new Set([key]))).toBe('unresolved')
    const noneDir = previewItem({
      resolved: {
        files: [resolvedFile('a.jar', { targetDirSource: 'NONE', unresolvedReason: '落位目录不存在' })],
        allResolved: false,
        anyMultiHit: false
      }
    })
    expect(classifyPreviewItem(noneDir, new Set())).toBe('unresolved')
  })

  it('多命中未确认 > 漂移 > 就绪', () => {
    const base = resolvedFile('a.jar', { multiHit: true, fromVersionCheck: 'DRIFT' })
    const item = previewItem({ resolved: { files: [base], allResolved: true, anyMultiHit: true } })
    expect(classifyPreviewItem(item, new Set())).toBe('multiHit')
    expect(classifyPreviewItem(item, new Set([key]))).toBe('drift')
    expect(classifyPreviewItem(previewItem({
      resolved: { files: [resolvedFile('a.jar')], allResolved: true, anyMultiHit: false }
    }), new Set())).toBe('ready')
  })
})

describe('阶段全景 (总进度带 / 胶囊链)', () => {
  const item = (patch: Record<string, unknown> = {}) => ({ status: 'RUNNING', ...patch } as ReleaseItemVO)

  it('坏 JSON / 空值 → 空表', () => {
    expect(parseStageStates(null)).toEqual({})
    expect(parseStageStates('not-json')).toEqual({})
  })

  it('七阶段链, 缺席 = 待执行', () => {
    const chain = buildStageChain(parseStageStates(JSON.stringify({
      RESOLVE: { status: 'SUCCESS' },
      TRANSFER: { status: 'RUNNING' }
    })))
    expect(chain).toHaveLength(7)
    expect(chain[0].status).toBe('SUCCESS')
    expect(chain[1].status).toBe('RUNNING')
    expect(chain[6]).toEqual({ stage: 'VERIFY', status: 'PENDING' })
  })

  it('总进度: stageStates TRANSFER/VERIFY SUCCESS 计数; DISTRIBUTED/SUCCESS 兼容', () => {
    const states = JSON.stringify({
      RESOLVE: { status: 'SUCCESS' },
      TRANSFER: { status: 'SUCCESS' },
      VERIFY: { status: 'SUCCESS' }
    })
    const progress = computePhaseProgress([
      item({ stageStatesJson: states, status: 'SUCCESS' }),
      item({ stageStatesJson: null, status: 'DISTRIBUTED' }),
      item({ stageStatesJson: null, status: 'PENDING' })
    ])
    expect(progress.distribution).toEqual({ done: 2, total: 3 })
    expect(progress.restart).toEqual({ done: 1, total: 3 })
  })
})

describe('滚动间隔与确认文案', () => {
  it('档位仅 0/15/30/60/120/300', () => {
    for (const n of [0, 15, 30, 60, 120, 300]) expect(validateRollingInterval(n)).toBe(true)
    expect(validateRollingInterval(10)).toBe(false)
  })

  it('确认文案带停止+启动窗口红线与滚动间隔', () => {
    const msg = buildCreateConfirmMessage({
      version: '2.4.0', count: 6, batchCount: 2, driftCount: 1, rollingIntervalSeconds: 30
    })
    expect(msg).toContain('30 秒')
    expect(msg).toContain('停止现有进程再启动新版本')
    expect(msg).toContain('验账漂移')
  })

  // 2026-11-29 回归: 滚动间隔语义是「单元内」滚动 (单元间永远并行)。
  // 历史文案写成「单元间等待」——与实现相反, 会让人算错整单耗时与爆炸半径。
  // 量词也必须是「实例」不是「台」: 一行 = 一个实例, 同机可跑同一服务集的多个实例。
  it('滚动间隔文案只说单元内, 不说单元间', () => {
    expect(describeRollingInterval(30, '发布单元')).toBe('发布单元内每个实例之间等待 30 秒')
    expect(describeRollingInterval(0, '发布单元')).toBe('发布单元内并行')
    expect(describeRollingInterval(undefined, '重启单元')).toBe('重启单元内并行')
    expect(describeRollingInterval(120, '重启单元')).not.toContain('单元间')
  })

  it('滚动间隔文案量词是「实例」不是「台/机器」', () => {
    for (const s of [0, 30, 300]) {
      const desc = describeRollingInterval(s, '发布单元')
      expect(desc).not.toContain('台')
      expect(desc).not.toContain('机器')
    }
  })

  it('确认文案用同一 helper (不漂移成单元间)', () => {
    const msg = buildCreateConfirmMessage({
      version: '2.4.0', count: 6, batchCount: 2, driftCount: 0, rollingIntervalSeconds: 30
    })
    expect(msg).toContain('发布单元内每个实例之间等待 30 秒')
    expect(msg).not.toContain('单元间')
    expect(msg).not.toContain('台实例')
  })
})
