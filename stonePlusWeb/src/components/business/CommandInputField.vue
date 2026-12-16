<template>
  <div class="cmd-field">
    <!-- 命令输入框 + 右下角放大编辑按钮 -->
    <div class="script-input">
      <el-input
        :model-value="modelValue"
        type="textarea"
        :rows="rows"
        :placeholder="placeholder"
        @update:model-value="(v: string) => emit('update:modelValue', v)"
      />
      <el-button
        class="script-input__expand"
        circle
        size="small"
        :icon="FullScreen"
        :aria-label="`放大编辑${kind === 'start' ? '启动' : '停止'}命令`"
        @click="editVisible = true"
      />
    </div>

    <div class="cmd-field__help-row">
      <el-button
        text
        size="small"
        type="primary"
        class="exec-help-toggle"
        @click="helpVisible = true"
      >
        帮助
      </el-button>
    </div>

    <!-- 放大编辑对话框 -->
    <ScriptEditDialog
      v-model:visible="editVisible"
      :model-value="modelValue"
      :title="kind === 'start' ? '编辑启动命令' : '编辑停止命令'"
      @update:model-value="(v: string) => emit('update:modelValue', v)"
    />

    <!-- 帮助对话框 -->
    <el-dialog
      v-model="helpVisible"
      :title="kind === 'start' ? '启动命令怎么填' : '停止命令怎么填'"
      width="760px"
      append-to-body
    >
      <!-- ============ 启动命令帮助 ============ -->
      <template v-if="kind === 'start'">
        <div class="exec-help">
          <section class="exec-help__sec">
            <h4 class="exec-help__sec-title">
              1. 怎么写
            </h4>
            <p>
              <b>直接写命令本体</b>，可带参数——就当你已经 SSH 登录到那台机器、
              站在部署目录里，敲下回车后会执行的那条命令。
            </p>
            <p>
              平台会自动帮你做三件事：
            </p>
            <ol class="exec-help__steps">
              <li>进入部署目录（命令里的相对路径、脚本相对引用都能找到）</li>
              <li>加载登录环境（<code>/etc/profile</code>、<code>~/.bash_profile</code>、<code>~/.bashrc</code> 里配置的环境变量都可用，如 <code>JAVA_HOME</code>、<code>$APP_HOME</code>）</li>
              <li>转入后台常驻，SSH 断开不影响服务运行</li>
            </ol>
            <p>
              所以<em>不要</em>写 <code>cd</code>、<code>nohup</code>、<code>&amp;</code>
              这些前缀——你只管写前台命令，平台负责守护。
            </p>
          </section>

          <section class="exec-help__sec">
            <h4 class="exec-help__sec-title">
              2. 常见写法
            </h4>
            <div
              v-for="(ex, i) in BASIC_EXAMPLES"
              :key="i"
              class="exec-help__example"
            >
              <pre class="exec-help__code">{{ ex.cmd }}</pre>
              <span class="exec-help__desc">{{ ex.desc }}</span>
            </div>
          </section>

          <section class="exec-help__sec">
            <h4 class="exec-help__sec-title">
              3. 多行 / 含管道等特殊符号的命令
            </h4>
            <p>
              命令包含多行，或含 <code>|</code> <code>&amp;</code> <code>;</code>
              <code>&gt;</code> <code>&lt;</code> <code>$</code> <code>\</code>
              等符号时，平台不会直接把命令串进 SSH 执行，而是：
            </p>
            <ol class="exec-help__steps">
              <li>把整段命令<strong>原样</strong>写入临时脚本 <code>/tmp/sp_xxx.sh</code></li>
              <li>用 <code>setsid</code> 后台执行该脚本（同样脱离终端常驻，SSH 断开不影响）</li>
              <li>执行结束后<strong>自动删除</strong>临时脚本，主机上不留残留</li>
            </ol>
            <p>
              因为脚本是原样落地，命令里的 <code>$变量</code>、引号、反引号都按
              <strong>脚本语义</strong>执行，不会因 SSH 通道二次转义而出错——和你本机写一个
              <code>.sh</code> 脚本再运行效果一致（脚本同样在登录环境下执行，环境变量可用）。
            </p>
            <div
              v-for="(ex, i) in SCRIPT_EXAMPLES"
              :key="i"
              class="exec-help__example"
            >
              <pre class="exec-help__code">{{ ex.cmd }}</pre>
              <span class="exec-help__desc">{{ ex.desc }}</span>
            </div>
          </section>

          <section class="exec-help__sec">
            <h4 class="exec-help__sec-title">
              4. 最终执行 &amp; 日志
            </h4>
            <p v-if="!execPreview">
              填写部署路径和命令后，这里会实时展示平台最终在主机上执行的完整命令。
            </p>
            <template v-else>
              <p>
                下面是平台根据你填写的命令自动包装出的<strong>最终执行形态</strong>——
                你的命令本体原样保留在内（<code>setsid</code> 后面的部分），
                外层的登录环境、进入目录、后台常驻都由平台负责，不用你手动写。
              </p>
              <pre class="exec-help__code">{{ execPreview }}</pre>
              <p
                v-if="execScriptMode"
                class="exec-help__note"
              >
                你的命令包含特殊符号 → 将按上面第 3 点方式走临时脚本执行。
              </p>
            </template>
            <p class="exec-help__note">
              <b>控制台输出去哪了：</b>平台默认通过 <code>&gt; /dev/null</code> 把控制台输出直接丢弃，
              不占磁盘、零维护。想保留控制台输出，分两种场景：
            </p>
            <p class="exec-help__note">
              ① <b>排障</b>时用「调试启动」（详情页点启动时可选）——控制台输出自动记录到部署目录的
              <code>.stoneplus-debug-start.log</code>（覆盖写，只保留最近一次）。平台刻意不让它当长期日志用：
              长驻服务运行期间输出会持续累积，文件会越撑越大。所以排障完成、服务正常启动后，
              建议改回正常启动——输出直接丢弃，不用操心磁盘占用和日志清理。
            </p>
            <p class="exec-help__note">
              ② 确实需要长期保留控制台输出（比如 console 日志有排查价值），在命令里自行重定向到日志文件，
              例如 <code>java -jar myapp.jar &gt; /opt/myapp/logs/app.log 2&gt;&amp;1</code>。
            </p>
          </section>
        </div>
      </template>

      <!-- ============ 停止命令帮助 ============ -->
      <template v-else>
        <div class="exec-help">
          <section class="exec-help__sec">
            <h4 class="exec-help__sec-title">
              1. 不填（推荐先这样）
            </h4>
            <p>
              留空时平台自动停止，分三步：
            </p>
            <ol class="exec-help__steps">
              <li>通知进程「请你退出」——等价于你在服务器上执行 <code>kill &lt;pid&gt;</code>（Linux 默认的停止方式），应用有机会正常收尾：保存数据、关闭连接、写完日志；它带起来的子进程会一并收到通知</li>
              <li>等进程退出，最多 30 秒（给收尾慢的服务留足时间）</li>
              <li>还没退出就强制结束（<code>kill -9</code>），连同子进程</li>
            </ol>
            <p>等价示意：</p>
            <pre class="exec-help__code">kill &lt;pid&gt;          # 通知退出，等待最多 30 秒
kill -9 &lt;pid&gt;       # 仍未退出 → 强制结束</pre>
            <p class="exec-help__note">
              每一步的等待轨迹都会记录在任务详情的命令记录里，可随时回查。
            </p>
            <p>
              停止时平台会请你选择是否「停止后观察」：默认不观察，进程一死立即判定成功。
              如果服务可能被守护脚本 /
              systemd 重新拉起，建议改选「观察约 20 秒」——被重新拉起会明确告警，
              而不是误标成「已停止」。
            </p>
          </section>

          <section class="exec-help__sec">
            <h4 class="exec-help__sec-title">
              2. 什么时候需要自己填
            </h4>
            <ul class="exec-help__steps">
              <li>应用需要先跑<strong>自己的关闭脚本</strong>（如 Tomcat <code>shutdown.sh</code>）</li>
              <li>停止前要先做别的事（如调用接口<strong>优雅下线</strong>再退出）</li>
              <li>应用对默认的退出通知没反应（极少见），只能直接强杀</li>
            </ul>
          </section>

          <section class="exec-help__sec">
            <h4 class="exec-help__sec-title">
              3. 怎么写 — ${MAIN_PID} 占位符
            </h4>
            <p>
              <code>${MAIN_PID}</code> 是占位符，执行时会被<strong>自动替换成当前实际进程号</strong>，
              不用自己查——多行里出现多处也一样，全部会被替换。典型写法：
            </p>
            <p class="exec-help__note">
              执行环境与启动命令完全一致：自动进入部署目录 + 登录环境（<code>/etc/profile</code>、
              <code>~/.bash_profile</code>、<code>~/.bashrc</code> 里的环境变量都可用，如 <code>$JAVA_HOME</code>）——
              因此<strong>可以直接写相对路径</strong>，如 <code>bin/shutdown.sh</code>。
            </p>
            <p class="exec-help__note">
              和启动命令一样<strong>支持多行</strong>：整段内容会原样写入临时脚本执行，
              <code>$</code>、引号、管道等符号都按脚本语义生效，无需担心转义问题。
            </p>
            <div
              v-for="(ex, i) in STOP_EXAMPLES"
              :key="i"
              class="exec-help__example"
            >
              <pre class="exec-help__code">{{ ex.cmd }}</pre>
              <span class="exec-help__desc">{{ ex.desc }}</span>
            </div>
          </section>

          <section class="exec-help__sec">
            <h4 class="exec-help__sec-title">
              4. ⚠️ 重要提醒
            </h4>
            <p>
              本节针对<strong>填了自己的停止命令</strong>的情况（留空走第 1 节默认策略，已内置兜底，无需担心）：
              平台先执行你的命令；命令跑完若进程还在，平台会<strong>自动强制结束兜底</strong>
              （<code>kill -9</code>，不会直接判失败）。
            </p>
            <p>
              但兜底是硬杀，应用没有收尾机会（数据可能没保存、连接没正常关闭）。所以建议
              <strong>让你的命令自己就能把进程停掉</strong>，而不是依赖兜底——比如命令里带上等待与强杀：
            </p>
            <pre class="exec-help__code">kill ${MAIN_PID} &amp;&amp; sleep 5 &amp;&amp; kill -9 ${MAIN_PID} 2&gt;/dev/null || true</pre>
            <p class="exec-help__note">
              或者直接用走完就能让进程退出的关闭脚本（如 <code>shutdown.sh</code>）。
            </p>
          </section>
        </div>
      </template>

      <template #footer>
        <el-button
          type="primary"
          @click="helpVisible = false"
        >
          知道了
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { FullScreen } from '@element-plus/icons-vue'
import ScriptEditDialog from '@/components/business/ScriptEditDialog.vue'

const props = withDefaults(
  defineProps<{
    /** 命令内容 (v-model) */
    modelValue: string
    /** start = 启动命令帮助; stop = 停止命令帮助 */
    kind: 'start' | 'stop'
    /** 部署路径 (启动命令实时执行预览用) */
    deployPath?: string
    placeholder?: string
    rows?: number
  }>(),
  { deployPath: '', placeholder: '', rows: 2 }
)

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()

/** 放大编辑对话框 / 帮助对话框 */
const editVisible = ref(false)
const helpVisible = ref(false)

// ============== 启动命令帮助内容 ==============

const BASIC_EXAMPLES: { cmd: string; desc: string }[] = [
  { cmd: 'java -jar myapp.jar --server.port=8080', desc: 'Java 服务（最常用）' },
  { cmd: 'bash /opt/myapp/start.sh', desc: '已有启动脚本' },
  { cmd: 'python3 /opt/myapp/app.py', desc: 'Python 服务' }
]

const SCRIPT_EXAMPLES: { cmd: string; desc: string }[] = [
  {
    cmd: 'export JAVA_HOME=/usr/local/jdk17\nexport PATH=$JAVA_HOME/bin:$PATH\njava -jar myapp.jar --server.port=8080',
    desc: '多行：先设置环境变量再启动'
  },
  {
    cmd: 'mkdir -p /opt/myapp/logs\njava -jar myapp.jar --server.port=8080 > /opt/myapp/logs/app.log 2>&1',
    desc: '多行：先建日志目录再启动（顺带把日志落到文件）'
  },
  {
    cmd: 'java -jar myapp.jar --server.port=8080 | tee /opt/myapp/logs/app.log',
    desc: '管道：输出同时进终端和日志文件'
  }
]

/** 含 shell 元字符 → 平台走临时脚本路径 (与后端 PATH2_TRIGGER 对齐) */
const SHELL_META_RE = /[\n|&;<>$\\`"'()]/

const execScriptMode = computed(() => SHELL_META_RE.test(props.modelValue.trim()))

/** 最终在主机上执行的命令实时预览 (与后端 ProcessStartCommandBuilder 路径 1/2 输出形态对齐) */
const execPreview = computed(() => {
  const cmd = props.modelValue.trim()
  const path = props.deployPath?.trim()
  if (!cmd) return ''
  if (!path) return '（填写部署路径后展示完整命令）'
  if (execScriptMode.value) {
    return [
      'cat > /tmp/sp_<uuid>.sh <<\'标记\'',
      '…你的命令原样写入脚本…',
      '标记',
      `bash -lc 'cd ${path} && ( setsid bash -lc /tmp/sp_<uuid>.sh > /dev/null 2>&1 < /dev/null & exit 0 ) ; echo STARTED'`
    ].join('\n')
  }
  return `bash -lc '. $HOME/.bashrc >/dev/null 2>&1 || true; cd ${path} && ( setsid ${cmd} > /dev/null 2>&1 < /dev/null & exit 0 ) ; echo STARTED'`
})

// ============== 停止命令帮助内容 ==============

const STOP_EXAMPLES: { cmd: string; desc: string }[] = [
  { cmd: 'kill ${MAIN_PID}', desc: '通知进程退出（默认策略第一步）' },
  { cmd: 'bin/shutdown.sh', desc: '调用应用自带关闭脚本（相对部署目录）' },
  {
    cmd: 'bin/stop.sh\nsleep 10\nkill -9 ${MAIN_PID} 2>/dev/null || true',
    desc: '多行：先跑关闭脚本 → 等待 → 未退出再兜底强杀'
  },
  {
    cmd: 'curl -X POST http://127.0.0.1:8080/actuator/shutdown',
    desc: 'Spring Boot actuator 优雅下线'
  },
  { cmd: 'kill -9 ${MAIN_PID}', desc: '直接强杀（跳过等待，兜底用）' }
]
</script>

<style scoped>
/* 命令输入框 — 撑满父容器, 右下角放大编辑按钮 */
.cmd-field {
  width: 100%;
}

.script-input {
  position: relative;
  width: 100%;
}

.script-input :deep(.el-textarea) {
  width: 100%;
}

.script-input :deep(.el-textarea__inner) {
  resize: none;
  padding-right: 36px;
}

.script-input__expand {
  position: absolute;
  right: 8px;
  bottom: 8px;
  z-index: 2;
  color: var(--sp-text-muted);
}

.script-input__expand:hover {
  color: var(--sp-brand-primary);
}

.cmd-field__help-row {
  margin-top: 4px;
}

.exec-help-toggle {
  padding: 0;
  font-size: var(--sp-font-size-sm);
}

/* ============ 帮助对话框 ============ */
.exec-help {
  color: var(--sp-text-secondary);
  font-size: var(--sp-font-size-sm);
  line-height: 1.7;
}

.exec-help__sec {
  margin-bottom: 16px;
}

.exec-help__sec:last-child {
  margin-bottom: 0;
}

.exec-help__sec-title {
  margin: 0 0 8px;
  padding-bottom: 6px;
  font-size: 14px;
  font-weight: 600;
  color: var(--sp-text-primary);
  border-bottom: 1px solid var(--sp-divider);
}

.exec-help p {
  margin: 0 0 8px;
}

.exec-help em {
  color: var(--sp-brand-primary);
  font-style: normal;
  font-weight: 500;
}

.exec-help code {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--sp-surface-subtle);
  color: var(--sp-brand-primary-deep);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}

.exec-help__example {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 8px;
}

.exec-help__code {
  flex: 1;
  min-width: 0;
  margin: 0;
  padding: 8px 12px;
  border-radius: 6px;
  background: #0f172a;
  color: #e2e8f0;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-all;
  overflow-x: auto;
}

.exec-help__desc {
  flex-shrink: 0;
  width: 190px;
  color: var(--sp-text-muted);
  font-size: 12px;
  padding-top: 8px;
}

.exec-help__steps {
  margin: 0 0 8px;
  padding-left: 18px;
}

.exec-help__steps li {
  margin-bottom: 2px;
}

.exec-help__note {
  color: var(--sp-text-muted);
  font-size: 12px;
}
</style>
