/**
 * 主机资产容量的"人类友好"展示。
 *
 * **进制一律 1024**, 与后端采集口径严格一致: `memoryTotalMb` 来自 `free -m` (MiB,
 * 字段名写 MB), `diskTotalGb` 来自 `lsblk` 字节数 ÷1024³ (GiB, 字段名写 GB)。
 * ⚠️ 别"顺手修正"成 1000 进制 —— 那样"标称 112TB 的机器"会显示成 121 TB,
 * 与运维对盘的认知 (以及厂商规格表) 对不上。
 *
 * 精度: 统一保留 1 位小数后**去掉尾随 `.0`** (`62.8 GB` / `376.2 GB` / `3.7 TB`) ——
 * 既比固定位数好读, 也不会把 `376.1630859375` 这种采集噪声暴露给用户。
 *
 * 换单位阈值取 1024 的整数次幂: 内存 < 1 GB 仍按 MB 显示 (512 MB 比 0.5 TB 直观),
 * 磁盘 < 1 TB 仍按 GB 显示 (310 GB 比 0.3 TB 直观)。
 */

/** 无效值 (null / undefined / NaN / 负数) 一律 `-`, 与主机详情页其余字段同口径 */
export const EMPTY_VALUE = '-'

const EMPTY = EMPTY_VALUE

/** 一档单位: 达到 `from` 即用该档 (按 `from` 降序排列, 末档 `from = 0` 兜底) */
interface Tier {
  from: number
  divisor: number
  unit: string
}

/** 保留 1 位小数并去掉尾随 `.0` (1024 MB → "1 GB" 而不是 "1.0 GB") */
function trim(value: number): string {
  const fixed = value.toFixed(1)
  return fixed.endsWith('.0') ? fixed.slice(0, -2) : fixed
}

function render(value: number | null | undefined, tiers: Tier[]): string {
  if (value == null || Number.isNaN(value) || value < 0) return EMPTY
  for (const tier of tiers) {
    if (value >= tier.from) return `${trim(value / tier.divisor)} ${tier.unit}`
  }
  return EMPTY
}

/**
 * 内存容量: 入参 **MB** (后端 `HostDetailVO.memoryTotalMb`)。
 *
 * 例: `512 → 512 MB` / `1024 → 1 GB` / `64265 → 62.8 GB` / `783977 → 765.6 GB`
 */
export function formatMemoryMb(mb: number | null | undefined): string {
  return render(mb, [
    { from: 1024 * 1024, divisor: 1024 * 1024, unit: 'TB' },
    { from: 1024, divisor: 1024, unit: 'GB' },
    { from: 0, divisor: 1, unit: 'MB' }
  ])
}

/**
 * 磁盘容量: 入参 **GB** (后端 `HostDetailVO.diskTotalGb`)。
 *
 * 例: `310 → 310 GB` / `1024 → 1 TB` / `3798 → 3.7 TB` / `112655 → 110 TB`
 */
export function formatDiskGb(gb: number | null | undefined): string {
  return render(gb, [
    { from: 1024, divisor: 1024, unit: 'TB' },
    { from: 0, divisor: 1, unit: 'GB' }
  ])
}

/** 主机规格摘要的入参 (只取用得到的三个采集字段) */
export interface HostSpec {
  cpuLogicalCores?: number | null
  memoryTotalMb?: number | null
  diskTotalGb?: number | null
}

/**
 * 主机规格一行摘要: `32 核 · 内存 62.8 GB · 磁盘 3.7 TB`。
 *
 * 用于主机资产列表的「配置」列 —— 单列承载 CPU / 内存 / 磁盘, 避免三列各占宽度把表格挤到
 * 横向滚动 (列表已有 IP/主机名/发行版/架构/状态/最近采集/标签/操作)。
 *
 * 三项**各自独立可缺**: 采集失败或只采到部分的机器, 缺的那项直接跳过而不是让整列变 `-`;
 * 三项全缺 (未采集) 才回退 `-`, 与详情页同口径。
 *
 * ⚠️ **内存与磁盘必须带标签, 不能只并排两个裸数字**: 两者的换单位规则各自独立
 * ({@link formatMemoryMb} 走 MB→GB→TB, {@link formatDiskGb} 走 GB→TB), 于是**单位会撞车** ——
 * 一台 64G 内存 + 50G 盘的机器会渲染成 `62.8 GB · 50 GB`, 两个 GB 谁是谁完全分不出来。
 * 加标签是唯一不必牺牲智能换算的解法 (强行让两者用不同单位反而会出现 `0.05 TB` 这种更差的表达)。
 *
 * ⚠️ **CPU 用逻辑核**, 与工作台 `CPU_CORE_BUCKETS` 分档同一口径: 物理核是 `lscpu` 拓扑 fallback
 * 的推导值, 虚拟化环境会退化成"等于逻辑核", 两处混用会出现"列表显示 16 核、看板把它分进 49-72 档"
 * 的对不上。
 */
export function formatHostSpec(spec: HostSpec): string {
  const parts: string[] = []
  const cores = spec.cpuLogicalCores
  if (cores != null && !Number.isNaN(cores) && cores > 0) parts.push(`${cores} 核`)
  const memory = formatMemoryMb(spec.memoryTotalMb)
  if (memory !== EMPTY) parts.push(`内存 ${memory}`)
  const disk = formatDiskGb(spec.diskTotalGb)
  if (disk !== EMPTY) parts.push(`磁盘 ${disk}`)
  return parts.length ? parts.join(' · ') : EMPTY
}
