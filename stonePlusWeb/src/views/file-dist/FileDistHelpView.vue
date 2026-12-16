<template>
  <PageHeader
    title="文件分发使用帮助"
    subtitle="批量传输文件与目录的配置、执行与结果说明"
  >
    <template #actions>
      <el-button
        :icon="Back"
        @click="router.push('/file-dist')"
      >
        返回列表
      </el-button>
    </template>
  </PageHeader>

  <div class="page-body help-page">
    <section>
      <h2>一、功能概述</h2>
      <p>
        文件分发用于将纳管主机或平台本机上的文件、目录批量传输至多台目标主机，
        并可在传输前后于目标主机执行自定义命令。单个任务最多 100 行、总传输量最大 1TB，
        单个文件或打包后的目录最大 20GB；传输超时会按文件大小自动放宽，无需手工估算。
      </p>
      <figure>
        <svg
          viewBox="0 0 680 150"
          xmlns="http://www.w3.org/2000/svg"
          role="img"
          aria-label="使用流程图"
        >
          <defs>
            <marker
              id="arrow"
              markerWidth="8"
              markerHeight="8"
              refX="7"
              refY="4"
              orient="auto"
            >
              <path
                d="M0,0 L8,4 L0,8 Z"
                fill="#909399"
              />
            </marker>
          </defs>
          <g>
            <rect
              x="18"
              y="28"
              width="122"
              height="52"
              rx="8"
              fill="#ecf5ff"
              stroke="#409eff"
            />
            <text
              x="79"
              y="59"
              text-anchor="middle"
              font-size="14"
              fill="#303133"
            >① 上传解析</text>
            <rect
              x="192"
              y="28"
              width="122"
              height="52"
              rx="8"
              fill="#ecf5ff"
              stroke="#409eff"
            />
            <text
              x="253"
              y="59"
              text-anchor="middle"
              font-size="14"
              fill="#303133"
            >② 预检</text>
            <rect
              x="366"
              y="28"
              width="122"
              height="52"
              rx="8"
              fill="#ecf5ff"
              stroke="#409eff"
            />
            <text
              x="427"
              y="59"
              text-anchor="middle"
              font-size="14"
              fill="#303133"
            >③ 执行</text>
            <rect
              x="540"
              y="28"
              width="122"
              height="52"
              rx="8"
              fill="#f0f9eb"
              stroke="#67c23a"
            />
            <text
              x="601"
              y="59"
              text-anchor="middle"
              font-size="14"
              fill="#303133"
            >④ 结果汇总</text>
            <line
              x1="140"
              y1="54"
              x2="188"
              y2="54"
              stroke="#909399"
              marker-end="url(#arrow)"
            />
            <line
              x1="314"
              y1="54"
              x2="362"
              y2="54"
              stroke="#909399"
              marker-end="url(#arrow)"
            />
            <line
              x1="488"
              y1="54"
              x2="536"
              y2="54"
              stroke="#909399"
              marker-end="url(#arrow)"
            />
            <text
              x="79"
              y="104"
              text-anchor="middle"
              font-size="11"
              fill="#909399"
            >填写模板上传</text>
            <text
              x="79"
              y="120"
              text-anchor="middle"
              font-size="11"
              fill="#909399"
            >校验格式并生成草稿</text>
            <text
              x="253"
              y="104"
              text-anchor="middle"
              font-size="11"
              fill="#909399"
            >连接源/目标机器核实</text>
            <text
              x="253"
              y="120"
              text-anchor="middle"
              font-size="11"
              fill="#909399"
            >文件、目录、磁盘空间</text>
            <text
              x="427"
              y="104"
              text-anchor="middle"
              font-size="11"
              fill="#909399"
            >按行传输</text>
            <text
              x="427"
              y="120"
              text-anchor="middle"
              font-size="11"
              fill="#909399"
            >实时展示进度</text>
            <text
              x="601"
              y="104"
              text-anchor="middle"
              font-size="11"
              fill="#909399"
            >成功/失败汇总</text>
            <text
              x="601"
              y="120"
              text-anchor="middle"
              font-size="11"
              fill="#909399"
            >失败原因与命令可追溯</text>
          </g>
        </svg>
        <figcaption>图 1 · 使用流程</figcaption>
      </figure>
      <ol>
        <li><b>上传解析</b>：填写 Excel 模板后上传，系统校验各列格式并生成草稿；格式错误的行会标红并说明原因。</li>
        <li><b>预检</b>：系统连接源与目标主机，核实源文件存在性与大小、目标目录可写性、磁盘剩余空间及目标同名文件，结果标注到行。</li>
        <li><b>执行</b>：各行独立传输，实时展示所处阶段与传输进度；任务执行后不支持中途取消，请确认无误后提交。</li>
        <li><b>结果汇总</b>：任务结束后按行汇总成功 / 失败 / 跳过数量，失败行附带错误原因与命令日志。</li>
      </ol>
      <p>
        草稿支持反复修正：在草稿页"重新上传"会用新的 Excel 整体替换行集（任务名称可同步修改），已提交或已结束的任务不可覆盖。
      </p>
    </section>

    <section>
      <h2>二、模板填写说明</h2>
      <p>
        每行描述一次传输，源与目标互不关联，可自由组合。<b>「目标父目录」列的填法两种模式一致</b>；
        差异仅在源侧（文件直接读取，目录自动打包解包）：
      </p>
      <div class="mode-cards">
        <div class="mode-card">
          <h3>文件模式</h3>
          <ul>
            <li>源路径：填写文件的完整路径，如 <code>/data/pkg/app.tar.gz</code>；</li>
            <li>目标父目录：填写，如 <code>/data/release</code>，文件将落位为 <code>/data/release/app.tar.gz</code>；</li>
            <li>"目标名称"选填：落位后的文件名，留空与源文件同名，填写即改名（如 <code>app-v2.tar.gz</code>）；</li>
            <li>传输内容与源文件逐字节一致（传输后自动校验）。</li>
          </ul>
        </div>
        <div class="mode-card">
          <h3>目录模式</h3>
          <ul>
            <li>源路径：填写目录路径，如 <code>/data/app/config</code>；</li>
            <li>目标父目录：填写，如 <code>/data/app</code>，目录将落位为 <code>/data/app/config</code>；</li>
            <li>平台自动完成打包、传输、解包，全程无需编写命令；</li>
            <li>"目标名称"选填：落位后的目录名，留空与源目录同名，填写即改名。</li>
          </ul>
        </div>
      </div>
      <el-table
        :data="COLUMN_GUIDE"
        size="small"
        border
        class="guide-table"
      >
        <el-table-column
          prop="col"
          label="列"
          width="180"
        />
        <el-table-column
          prop="required"
          label="必填"
          width="70"
        />
        <el-table-column
          prop="desc"
          label="说明"
        />
      </el-table>
      <p class="note">
        首行为示例行（单元格带"(示例)"后缀），上传时自动忽略；四个下拉列（源位置、源类型、目录不存在时创建、目标已存在时）在模板中已内置可选值，请勿手填其他内容。
      </p>
    </section>

    <section>
      <h2>三、单行传输过程</h2>
      <p>
        传输链路由两个维度决定：<b>源位置</b>（远端主机 / 平台本机）决定源的读取方式，
        <b>源类型</b>（文件 / 目录）决定目标侧的落位方式。以下按源位置分两组，每组内按源类型分两条链路。
        传输过程中平台仅作流式中转，文件不落盘；目标侧先写入临时文件，内容校验通过后才落位为正式文件，
        因此传输中断不会在目标机器上留下不完整的文件。
      </p>
      <h3 class="group-h">
        3.1 源位置 = 远端主机
      </h3>
      <p>
        源侧经 SFTP 读取；目录模式先在源主机上打包为临时归档包，再开始传输。
      </p>
      <figure>
        <svg
          viewBox="0 0 680 380"
          xmlns="http://www.w3.org/2000/svg"
          role="img"
          aria-label="单行传输过程图（文件模式与目录模式）"
        >
          <text
            x="16"
            y="24"
            font-size="13"
            font-weight="600"
            fill="#409eff"
          >文件模式</text>
          <rect
            x="16"
            y="34"
            width="160"
            height="56"
            rx="8"
            fill="#f0f9eb"
            stroke="#67c23a"
          />
          <text
            x="96"
            y="58"
            text-anchor="middle"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >源：文件</text>
          <text
            x="96"
            y="78"
            text-anchor="middle"
            font-size="11"
            fill="#909399"
          >直接读取</text>
          <line
            x1="176"
            y1="62"
            x2="250"
            y2="62"
            stroke="#909399"
            marker-end="url(#h-arrow)"
          />
          <text
            x="214"
            y="54"
            text-anchor="middle"
            font-size="10"
            fill="#909399"
          >SFTP 读取</text>
          <rect
            x="254"
            y="40"
            width="124"
            height="44"
            rx="8"
            fill="#ecf5ff"
            stroke="#409eff"
          />
          <text
            x="316"
            y="57"
            text-anchor="middle"
            font-size="12"
            font-weight="600"
            fill="#303133"
          >平台 · 流式中转</text>
          <text
            x="316"
            y="74"
            text-anchor="middle"
            font-size="10"
            fill="#909399"
          >文件不落盘</text>
          <line
            x1="378"
            y1="62"
            x2="450"
            y2="62"
            stroke="#909399"
            marker-end="url(#h-arrow)"
          />
          <text
            x="415"
            y="54"
            text-anchor="middle"
            font-size="10"
            fill="#909399"
          >SFTP 写入</text>
          <rect
            x="454"
            y="16"
            width="210"
            height="152"
            rx="8"
            fill="#fdf6ec"
            stroke="#e6a23c"
          />
          <text
            x="559"
            y="38"
            text-anchor="middle"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >目标 · 文件模式</text>
          <text
            x="466"
            y="58"
            font-size="11"
            fill="#606266"
          >1. 创建目标目录（按需）</text>
          <text
            x="466"
            y="74"
            font-size="11"
            fill="#409eff"
          >2. 传输前命令（选填 · 用户编写）</text>
          <text
            x="466"
            y="90"
            font-size="11"
            fill="#606266"
          >3. 写入临时文件</text>
          <text
            x="466"
            y="106"
            font-size="11"
            fill="#606266"
          >4. 内容校验（一致性比对）</text>
          <text
            x="466"
            y="122"
            font-size="11"
            fill="#e6a23c"
          >5. 备份旧文件（平台自动 · 按策略）</text>
          <text
            x="466"
            y="138"
            font-size="11"
            fill="#606266"
          >6. 原子落位（临时→正式）</text>
          <text
            x="466"
            y="154"
            font-size="11"
            fill="#409eff"
          >7. 传输后命令（选填 · 用户编写）</text>

          <line
            x1="16"
            y1="180"
            x2="664"
            y2="180"
            stroke="#dcdfe6"
            stroke-dasharray="4 4"
          />
          <text
            x="16"
            y="202"
            font-size="13"
            font-weight="600"
            fill="#409eff"
          >目录模式</text>
          <rect
            x="16"
            y="212"
            width="160"
            height="56"
            rx="8"
            fill="#f0f9eb"
            stroke="#67c23a"
          />
          <text
            x="96"
            y="236"
            text-anchor="middle"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >源：目录</text>
          <text
            x="96"
            y="256"
            text-anchor="middle"
            font-size="11"
            fill="#909399"
          >自动打包（归档，不压缩）</text>
          <line
            x1="176"
            y1="240"
            x2="250"
            y2="240"
            stroke="#909399"
            marker-end="url(#h-arrow)"
          />
          <text
            x="214"
            y="232"
            text-anchor="middle"
            font-size="10"
            fill="#909399"
          >SFTP 读取</text>
          <rect
            x="254"
            y="218"
            width="124"
            height="44"
            rx="8"
            fill="#ecf5ff"
            stroke="#409eff"
          />
          <text
            x="316"
            y="235"
            text-anchor="middle"
            font-size="12"
            font-weight="600"
            fill="#303133"
          >平台 · 流式中转</text>
          <text
            x="316"
            y="252"
            text-anchor="middle"
            font-size="10"
            fill="#909399"
          >文件不落盘</text>
          <line
            x1="378"
            y1="232"
            x2="450"
            y2="232"
            stroke="#909399"
            marker-end="url(#h-arrow)"
          />
          <text
            x="415"
            y="224"
            text-anchor="middle"
            font-size="10"
            fill="#909399"
          >SFTP 写入</text>
          <rect
            x="454"
            y="202"
            width="210"
            height="152"
            rx="8"
            fill="#fdf6ec"
            stroke="#e6a23c"
          />
          <text
            x="559"
            y="224"
            text-anchor="middle"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >目标 · 目录模式</text>
          <text
            x="466"
            y="244"
            font-size="11"
            fill="#606266"
          >1. 创建目标目录（按需）</text>
          <text
            x="466"
            y="260"
            font-size="11"
            fill="#409eff"
          >2. 传输前命令（选填 · 用户编写）</text>
          <text
            x="466"
            y="276"
            font-size="11"
            fill="#606266"
          >3. 写入临时归档包</text>
          <text
            x="466"
            y="292"
            font-size="11"
            fill="#606266"
          >4. 内容校验（一致性比对）</text>
          <text
            x="466"
            y="308"
            font-size="11"
            fill="#e6a23c"
          >5. 备份旧目录（平台自动 · 按策略）</text>
          <text
            x="466"
            y="324"
            font-size="11"
            fill="#606266"
          >6. 解包暂存后原子落位 · 清理归档包</text>
          <text
            x="466"
            y="340"
            font-size="11"
            fill="#409eff"
          >7. 传输后命令（选填 · 用户编写）</text>
          <defs>
            <marker
              id="h-arrow"
              markerWidth="8"
              markerHeight="8"
              refX="7"
              refY="4"
              orient="auto"
            >
              <path
                d="M0,0 L8,4 L0,8 Z"
                fill="#909399"
              />
            </marker>
          </defs>
        </svg>
        <figcaption>图 2 · 源为远端主机（文件模式 / 目录模式）</figcaption>
      </figure>
      <p class="note">
        目录模式的打包发生在源主机上：平台在源侧生成临时归档包
        （<code>.stoneplus-dist-pack.任务标记.目录名.tar</code>），同任务同目录只打包一次，任务结束后自动清理。
        传输完成后自动比对源与目标内容（MD5），"成功"即代表目标文件与源完全一致。
      </p>
      <p class="note">
        图中蓝色为<b>用户编写的命令</b>（传输前 / 传输后命令，选填），橙色为<b>平台自动执行的备份</b>：
        备份由该行"目标已存在时"策略驱动——策略为"备份后覆盖"时平台自动完成备份，无需在命令中自行编写备份或改名逻辑；
        策略为"覆盖"时不备份；策略为"跳过"时该行直接结束，不会执行传输。命令仅用于业务准备与收尾（如停服务、解压、重启服务）。
      </p>

      <h3 class="group-h">
        3.2 源位置 = 平台本机
      </h3>
      <p>
        平台直接读取本地磁盘，不建立源侧连接；目录模式在平台本地打包并流式直出。
      </p>
      <figure>
        <svg
          viewBox="0 0 680 380"
          xmlns="http://www.w3.org/2000/svg"
          role="img"
          aria-label="单行传输过程图（平台本机源）"
        >
          <text
            x="16"
            y="24"
            font-size="13"
            font-weight="600"
            fill="#409eff"
          >文件模式</text>
          <rect
            x="16"
            y="34"
            width="270"
            height="56"
            rx="8"
            fill="#f0f9eb"
            stroke="#67c23a"
          />
          <text
            x="151"
            y="58"
            text-anchor="middle"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >平台本机 · 源与中转合一</text>
          <text
            x="151"
            y="78"
            text-anchor="middle"
            font-size="11"
            fill="#909399"
          >本地流读取文件（无源侧 SSH 连接）</text>
          <line
            x1="286"
            y1="62"
            x2="450"
            y2="62"
            stroke="#909399"
            marker-end="url(#l-arrow)"
          />
          <text
            x="368"
            y="54"
            text-anchor="middle"
            font-size="10"
            fill="#909399"
          >SFTP 写入</text>
          <rect
            x="454"
            y="16"
            width="210"
            height="152"
            rx="8"
            fill="#fdf6ec"
            stroke="#e6a23c"
          />
          <text
            x="559"
            y="38"
            text-anchor="middle"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >目标 · 文件模式</text>
          <text
            x="466"
            y="58"
            font-size="11"
            fill="#606266"
          >1. 创建目标目录（按需）</text>
          <text
            x="466"
            y="74"
            font-size="11"
            fill="#409eff"
          >2. 传输前命令（选填 · 用户编写）</text>
          <text
            x="466"
            y="90"
            font-size="11"
            fill="#606266"
          >3. 写入临时文件</text>
          <text
            x="466"
            y="106"
            font-size="11"
            fill="#606266"
          >4. 内容校验（一致性比对）</text>
          <text
            x="466"
            y="122"
            font-size="11"
            fill="#e6a23c"
          >5. 备份旧文件（平台自动 · 按策略）</text>
          <text
            x="466"
            y="138"
            font-size="11"
            fill="#606266"
          >6. 原子落位（临时→正式）</text>
          <text
            x="466"
            y="154"
            font-size="11"
            fill="#409eff"
          >7. 传输后命令（选填 · 用户编写）</text>

          <line
            x1="16"
            y1="180"
            x2="664"
            y2="180"
            stroke="#dcdfe6"
            stroke-dasharray="4 4"
          />
          <text
            x="16"
            y="202"
            font-size="13"
            font-weight="600"
            fill="#409eff"
          >目录模式</text>
          <rect
            x="16"
            y="212"
            width="270"
            height="56"
            rx="8"
            fill="#f0f9eb"
            stroke="#67c23a"
          />
          <text
            x="151"
            y="236"
            text-anchor="middle"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >平台本机 · 源与中转合一</text>
          <text
            x="151"
            y="256"
            text-anchor="middle"
            font-size="11"
            fill="#909399"
          >本地打包并流式直出（零临时文件）</text>
          <line
            x1="286"
            y1="240"
            x2="450"
            y2="240"
            stroke="#909399"
            marker-end="url(#l-arrow)"
          />
          <text
            x="368"
            y="232"
            text-anchor="middle"
            font-size="10"
            fill="#909399"
          >SFTP 写入</text>
          <rect
            x="454"
            y="202"
            width="210"
            height="152"
            rx="8"
            fill="#fdf6ec"
            stroke="#e6a23c"
          />
          <text
            x="559"
            y="224"
            text-anchor="middle"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >目标 · 目录模式</text>
          <text
            x="466"
            y="244"
            font-size="11"
            fill="#606266"
          >1. 创建目标目录（按需）</text>
          <text
            x="466"
            y="260"
            font-size="11"
            fill="#409eff"
          >2. 传输前命令（选填 · 用户编写）</text>
          <text
            x="466"
            y="276"
            font-size="11"
            fill="#606266"
          >3. 写入临时归档包</text>
          <text
            x="466"
            y="292"
            font-size="11"
            fill="#606266"
          >4. 内容校验（一致性比对）</text>
          <text
            x="466"
            y="308"
            font-size="11"
            fill="#e6a23c"
          >5. 备份旧目录（平台自动 · 按策略）</text>
          <text
            x="466"
            y="324"
            font-size="11"
            fill="#606266"
          >6. 解包暂存后原子落位 · 清理归档包</text>
          <text
            x="466"
            y="340"
            font-size="11"
            fill="#409eff"
          >7. 传输后命令（选填 · 用户编写）</text>
          <defs>
            <marker
              id="l-arrow"
              markerWidth="8"
              markerHeight="8"
              refX="7"
              refY="4"
              orient="auto"
            >
              <path
                d="M0,0 L8,4 L0,8 Z"
                fill="#909399"
              />
            </marker>
          </defs>
        </svg>
        <figcaption>图 3 · 源为平台本机（文件模式 / 目录模式）</figcaption>
      </figure>
      <p class="note">
        本机源不建立任何源侧连接；目录在平台本地打包并流式直出，平台与源侧均不留临时文件。
        目标侧处理顺序与图 2 一致，备份同样由"目标已存在时"策略驱动、平台自动完成。
      </p>
      <el-collapse class="flow-detail">
        <el-collapse-item
          title="展开完整流程明细：各阶段平台动作与临时文件"
          name="flow"
        >
          <el-table
            :data="FLOW_DETAIL"
            size="small"
            border
          >
            <el-table-column
              prop="stage"
              label="阶段"
              width="110"
            />
            <el-table-column
              prop="where"
              label="执行位置"
              width="120"
            />
            <el-table-column
              prop="action"
              label="平台动作"
            />
            <el-table-column
              prop="artifact"
              label="产生的临时内容"
              width="280"
            />
          </el-table>
          <p class="collapse-note">
            所有以 <code>.stoneplus-dist-</code> 开头的名称都是平台自动创建、自动清理的临时内容，
            归属可辨、请勿手工保存重要数据到这些名称下；备份（stoneplus-dist-bak）除外——它专门为回退保留。
          </p>
        </el-collapse-item>
      </el-collapse>
    </section>

    <section>
      <h2>四、目标已存在时的三种策略</h2>
      <h3 class="group-h">
        4.1 文件模式
      </h3>
      <figure>
        <svg
          viewBox="0 0 680 176"
          xmlns="http://www.w3.org/2000/svg"
          role="img"
          aria-label="文件模式的目标已存在策略图"
        >
          <rect
            x="16"
            y="60"
            width="170"
            height="56"
            rx="8"
            fill="#fef0f0"
            stroke="#f56c6c"
          />
          <text
            x="101"
            y="84"
            text-anchor="middle"
            font-size="13"
            fill="#303133"
          >落位路径</text>
          <text
            x="101"
            y="104"
            text-anchor="middle"
            font-size="13"
            fill="#303133"
          >已存在同名文件</text>
          <line
            x1="186"
            y1="88"
            x2="294"
            y2="28"
            stroke="#909399"
            marker-end="url(#arrow4f)"
          />
          <line
            x1="186"
            y1="88"
            x2="294"
            y2="88"
            stroke="#909399"
            marker-end="url(#arrow4f)"
          />
          <line
            x1="186"
            y1="88"
            x2="294"
            y2="148"
            stroke="#909399"
            marker-end="url(#arrow4f)"
          />
          <rect
            x="300"
            y="8"
            width="364"
            height="44"
            rx="8"
            fill="#f4f4f5"
            stroke="#909399"
          />
          <text
            x="314"
            y="26"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >跳过</text>
          <text
            x="314"
            y="44"
            font-size="12"
            fill="#606266"
          >该行不传输，目标文件保持原样，行标记为"已跳过"</text>
          <rect
            x="300"
            y="66"
            width="364"
            height="44"
            rx="8"
            fill="#f0f9eb"
            stroke="#67c23a"
          />
          <text
            x="314"
            y="84"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >备份后覆盖</text>
          <text
            x="314"
            y="102"
            font-size="12"
            fill="#606266"
          >原文件复制为 名称.stoneplus-dist-bak.时间戳 后写入新文件</text>
          <rect
            x="300"
            y="124"
            width="364"
            height="44"
            rx="8"
            fill="#fdf6ec"
            stroke="#e6a23c"
          />
          <text
            x="314"
            y="142"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >覆盖</text>
          <text
            x="314"
            y="160"
            font-size="12"
            fill="#606266"
          >不备份，直接以传输内容替换原文件</text>
          <defs>
            <marker
              id="arrow4f"
              markerWidth="8"
              markerHeight="8"
              refX="7"
              refY="4"
              orient="auto"
            >
              <path
                d="M0,0 L8,4 L0,8 Z"
                fill="#909399"
              />
            </marker>
          </defs>
        </svg>
        <figcaption>图 4 · 文件模式的目标已存在策略</figcaption>
      </figure>
      <h3 class="group-h">
        4.2 目录模式
      </h3>
      <figure>
        <svg
          viewBox="0 0 680 176"
          xmlns="http://www.w3.org/2000/svg"
          role="img"
          aria-label="目录模式的目标已存在策略图"
        >
          <rect
            x="16"
            y="60"
            width="170"
            height="56"
            rx="8"
            fill="#fef0f0"
            stroke="#f56c6c"
          />
          <text
            x="101"
            y="84"
            text-anchor="middle"
            font-size="13"
            fill="#303133"
          >落位路径</text>
          <text
            x="101"
            y="104"
            text-anchor="middle"
            font-size="13"
            fill="#303133"
          >已存在同名目录</text>
          <line
            x1="186"
            y1="88"
            x2="294"
            y2="28"
            stroke="#909399"
            marker-end="url(#arrow4d)"
          />
          <line
            x1="186"
            y1="88"
            x2="294"
            y2="88"
            stroke="#909399"
            marker-end="url(#arrow4d)"
          />
          <line
            x1="186"
            y1="88"
            x2="294"
            y2="148"
            stroke="#c0c4cc"
            stroke-dasharray="5 4"
            marker-end="url(#arrow4d)"
          />
          <rect
            x="300"
            y="8"
            width="364"
            height="44"
            rx="8"
            fill="#f4f4f5"
            stroke="#909399"
          />
          <text
            x="314"
            y="26"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >跳过</text>
          <text
            x="314"
            y="44"
            font-size="12"
            fill="#606266"
          >该行不传输，目标目录保持原样，行标记为"已跳过"</text>
          <rect
            x="300"
            y="66"
            width="364"
            height="44"
            rx="8"
            fill="#f0f9eb"
            stroke="#67c23a"
          />
          <text
            x="314"
            y="84"
            font-size="13"
            font-weight="600"
            fill="#303133"
          >备份后覆盖</text>
          <text
            x="314"
            y="102"
            font-size="12"
            fill="#606266"
          >原目录改名（零拷贝）为 名称.stoneplus-dist-bak.时间戳 后解包</text>
          <rect
            x="300"
            y="124"
            width="364"
            height="44"
            rx="8"
            fill="#f4f4f5"
            stroke="#c0c4cc"
            stroke-dasharray="5 4"
          />
          <text
            x="314"
            y="142"
            font-size="13"
            font-weight="600"
            fill="#909399"
          >覆盖（目录模式不提供）</text>
          <text
            x="314"
            y="160"
            font-size="12"
            fill="#909399"
          >目录替换涉及整目录删除，平台不提供该选项</text>
          <defs>
            <marker
              id="arrow4d"
              markerWidth="8"
              markerHeight="8"
              refX="7"
              refY="4"
              orient="auto"
            >
              <path
                d="M0,0 L8,4 L0,8 Z"
                fill="#909399"
              />
            </marker>
          </defs>
        </svg>
        <figcaption>图 5 · 目录模式的目标已存在策略（不提供"覆盖"）</figcaption>
      </figure>
      <p class="note">
        两种模式的备份均由平台自动完成，备份名统一带
        <code>.stoneplus-dist-bak.时间戳</code> 平台标记，需要回退时将其改回原名即可；
        备份文件不会参与"目标已存在"判定。差异点：文件模式为<b>复制</b>（原文件保留属主与权限，随后写入新文件），
        目录模式为<b>改名</b>（零拷贝、瞬间完成，随后解包落位新目录）。
      </p>
    </section>

    <section>
      <h2>五、结果查看</h2>
      <ul>
        <li>行状态含义：<b>待执行</b>（排队中）、<b>执行中</b>（显示当前阶段与传输进度、实时速度）、<b>成功</b>（内容校验通过并已落位）、<b>失败</b>（展开行查看错误原因）、<b>已跳过</b>（该行策略为跳过且目标已存在）、<b>无效</b>（格式校验或预检未通过，不参与执行）、<b>已取消</b>；</li>
        <li>执行中的行显示所处阶段与传输进度；结束的行显示传输总量与平均速度；</li>
        <li>失败原因在行首展开查看；"查看命令日志"记录该行执行过的每条命令及其输出，用于失败排查；</li>
        <li>任务详情页顶部展示行数汇总（有效 / 无效）与执行结果计数，支持按状态筛选与分页浏览；</li>
        <li>任务整体状态（有效行全部成功 / 部分成功 / 有效行全部失败）仅统计<b>参与执行的行</b>：无效行未参与执行，按"跳过"策略处理的行不计入失败。</li>
      </ul>
    </section>

    <section>
      <h2>六、常见问题</h2>
      <ul>
        <li><b>上传提示某行无效</b>：按行上的错误提示修正 Excel，在草稿页重新上传覆盖即可；</li>
        <li><b>预检失败</b>：预检结果为远端机器的实际状态（源文件不存在、目录不可写、磁盘空间不足等），处理后在草稿页重新预检；</li>
        <li><b>预检通过后仍失败</b>：预检与执行之间远端状态可能变化，执行阶段会再次核实并以执行结果为准；</li>
        <li><b>路径末尾带不带 / 均可</b>：源路径、目标父目录、目标名称末尾的 `/` 会自动去除，两种写法完全等价；</li>
        <li><b>超过限制</b>：单任务最多 100 行、总传输量最大 1TB、单文件或目录最大 20GB，超出时请拆分为多个任务。</li>
      </ul>
    </section>
  </div>
</template>

<script setup lang="ts">
import { Back } from '@element-plus/icons-vue'
import { useRouter } from 'vue-router'
import PageHeader from '@/components/common/PageHeader.vue'

const router = useRouter()

/** 14 列模板填写说明 (与 FileDistTemplate.COLUMN_HEADERS 顺序一致); 文件/目录模式的分模式差异见上方卡片 */
/**
 * 完整流程明细 (帮助页折叠表): 阶段顺序与后端行状态机一致,
 * 临时内容名称与 FileDistPaths 平台标记命名族逐字对齐。
 */
const FLOW_DETAIL = [
  {
    stage: '打包',
    where: '源主机',
    action: '仅目录模式：将源目录归档为单个文件（不压缩）；同任务同目录只打包一次，后续行直接复用',
    artifact: '.stoneplus-dist-pack.{任务标记}.{目录名}.tar（任务结束后自动清理）'
  },
  {
    stage: '源校验',
    where: '源主机',
    action: '对打包产物（文件模式=源文件）计算校验值，作为传输后一致性比对的基准',
    artifact: '—'
  },
  {
    stage: '传输',
    where: '源 → 平台 → 目标',
    action: '流式中转，平台磁盘不落盘；每 2 秒回写一次进度',
    artifact: '目标侧：目录= .stoneplus-dist-pack.{任务标记}.{行号}.tar；文件= {落位路径}.stoneplus-dist-tmp'
  },
  {
    stage: '内容校验',
    where: '目标主机',
    action: '对目标侧临时内容计算校验值并与源侧比对，不一致该行失败、临时内容清理、原目标不动',
    artifact: '—'
  },
  {
    stage: '备份',
    where: '目标主机',
    action: '仅策略为"备份后覆盖"且目标已存在时：文件=复制保留副本；目录=整体改名（零拷贝）',
    artifact: '{名称}.stoneplus-dist-bak.{时间戳}（长期保留，回退时改回原名即可）'
  },
  {
    stage: '落位',
    where: '目标主机',
    action: '文件：临时文件改名到位；目录：先解包到平台暂存目录，再把解出的目录改名到位（源目录永不触碰）',
    artifact: '目录模式产生暂存目录 .stoneplus-dist-unpack.{任务标记}.{行号}（落位后立即删除）'
  },
  {
    stage: '清理',
    where: '源主机 / 目标主机',
    action: '删除打包产物、目标侧临时文件与暂存目录（全部带 .stoneplus-dist- 标记，可识别、可安全删除）',
    artifact: '—'
  },
  {
    stage: '传输后命令',
    where: '目标主机',
    action: '执行该行填写的传输后命令（选填）；失败时文件已落位成功，该行仍判失败',
    artifact: '—'
  }
]

const COLUMN_GUIDE = [
  { col: '行号', required: '必填', desc: '顺序编号，仅用于展示定位，不参与执行' },
  { col: '源位置', required: '必填', desc: '远端主机 / 平台本机（下拉选择）' },
  { col: '源类型', required: '必填', desc: '文件 / 目录（下拉选择），决定该行走哪种模式（见上方说明）' },
  { col: '源主机IP', required: '本机源不填', desc: '源位置为"远端主机"时填写纳管主机 IP' },
  { col: '源账号', required: '本机源不填', desc: '该主机下的 SSH 账号用户名，需与 IP 匹配' },
  { col: '源路径', required: '必填', desc: '绝对路径，按所选模式填写（见上方说明）' },
  { col: '目标主机IP', required: '必填', desc: '接收文件的纳管主机 IP' },
  { col: '目标账号', required: '必填', desc: '目标主机上的 SSH 账号用户名' },
  { col: '目标父目录', required: '必填', desc: '内容将落在此目录下；不存在时配合「目录不存在时创建」逐级创建' },
  { col: '目标名称', required: '选填', desc: '落位后的名称，两种模式都可选填；留空与源名称同名，填写即改名' },
  { col: '目录不存在时创建', required: '必填', desc: '是 / 否；选"是"时目标父目录不存在则自动逐级创建' },
  { col: '目标已存在时', required: '必填', desc: '跳过 / 覆盖 / 备份后覆盖（下拉选择）；目录模式不支持"覆盖"' },
  { col: '传输前命令', required: '选填', desc: '在目标主机执行，用于传输前准备（如停服务、清理旧文件）；可多行' },
  { col: '传输后命令', required: '选填', desc: '在目标主机执行，用于传输后处理（如解压、改名、重启服务）；失败时该行判失败' }
]
</script>

<style scoped>
section {
  margin-bottom: 32px;
}

h2 {
  margin: 0 0 12px;
  font-size: 16px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  border-left: 3px solid var(--el-color-primary);
  padding-left: 10px;
}

.group-h {
  margin: 22px 0 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--el-color-primary);
}

p,
li {
  font-size: 13.5px;
  line-height: 1.8;
  color: var(--el-text-color-regular);
}

ol,
ul {
  padding-left: 22px;
  margin: 8px 0;
}

figure {
  margin: 14px 0;
  padding: 14px;
  background: var(--el-fill-color-lighter);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
}

figure svg {
  display: block;
  width: 100%;
  height: auto;
}

figcaption {
  margin-top: 8px;
  text-align: center;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.note {
  padding: 8px 12px;
  background: var(--el-color-info-light-9);
  border-radius: 6px;
}

.flow-detail {
  margin-top: 14px;
}

.collapse-note {
  margin: 10px 0 0;
  font-size: 12.5px;
  color: var(--el-text-color-secondary);
}

.mode-cards {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
  margin: 12px 0;
}

.mode-card {
  padding: 12px 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-fill-color-lighter);
}

.mode-card h3 {
  margin: 0 0 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--el-color-primary);
}

.mode-card ul {
  margin: 0;
}

.guide-table {
  margin-top: 4px;
}

code {
  padding: 1px 6px;
  background: var(--el-fill-color);
  border-radius: 4px;
  font-size: 12px;
  word-break: break-all;
}
</style>
