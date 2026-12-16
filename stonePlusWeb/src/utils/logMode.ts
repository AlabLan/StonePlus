import type { StreamParser } from '@codemirror/language'

/**
 * 日志格式高亮 — 行式 tokenizer (V13.4 PR-5, 零新依赖)。
 *
 * <p>为什么用 {@code StreamLanguage} 而不是引一个"日志语言包": 日志天然是
 * <b>逐行自包含</b>的, 这正是 StreamParser 的适用场景; 而现成的日志语言包并不存在
 * (CodeMirror 官方与社区都没有), 自己写一个 60 行的行式 tokenizer 反而更可控。
 *
 * <p><b>颜色不是我们挑的, 是编辑器主题给的</b> —— {@code token()} 只返回
 * <b>tag 名</b>, 由 {@code @codemirror/language} 的 {@code defaultHighlightStyle} 决定色号
 * (见下表)。这样有个直接好处: 日志配的色和编辑器里其它语言完全同一套观感, 且不必引入
 * {@code @lezer/highlight} (它没在 package.json 里, 用 {@code tags} 对象自定义配色就得加依赖)。
 * 代价是没法把某一级调成别的颜色 —— 想改色号请改这个文件里的 token 名, 或者日后引入
 * {@code HighlightStyle} 自己定义一套。
 *
 * <table>
 *   <caption>token 名 → 实际颜色 ({@code defaultHighlightStyle})</caption>
 *   <tr><td>{@code invalid}</td><td><b>#f00 正红</b></td><td>ERROR / FATAL / SEVERE / CRITICAL / PANIC / EMERG / ALERT</td></tr>
 *   <tr><td>{@code string.special}</td><td>#e40 橙</td><td>WARN / WARNING</td></tr>
 *   <tr><td>{@code className}</td><td>#167 蓝</td><td>INFO / NOTICE</td></tr>
 *   <tr><td>{@code comment}</td><td>#940 棕</td><td>DEBUG / TRACE / 栈帧整行 / {@code Caused by:}</td></tr>
 *   <tr><td>{@code meta}</td><td>#404740 深灰</td><td>时间戳 (ISO / nginx 方括号 / syslog / 纯时间)</td></tr>
 *   <tr><td>{@code variableName.definition}</td><td>#00f 蓝</td><td>{@code [main]} 这类线程名 / logger 名</td></tr>
 *   <tr><td>{@code literal}</td><td>#164 深绿</td><td>IP[:端口] / 数字 (含 HTTP 状态码)</td></tr>
 *   <tr><td>{@code keyword}</td><td>#708 紫</td><td>HTTP 方法</td></tr>
 *   <tr><td>{@code string}</td><td>#a11 暗红</td><td>引号串 (nginx access log 的请求串整段)</td></tr>
 * </table>
 *
 * <p><b>已知边界</b> (行式 tokenizer 的固有局限, 不是 bug):
 * <ul>
 *   <li>多行栈 / 多行 JSON 只能按行着色, 不做结构解析</li>
 *   <li>不做"整行背景淡色"—— 那是行装饰 ({@code Decoration.line}) 的活, StreamParser 只能给
 *       命中的文本片段上色; 栈帧的"整行淡色"是靠"在行首一次性消费整行"近似出来的</li>
 *   <li>超大日志仍受预览的 5MB 截断限制, 看全量还是终端 {@code tail -f} 更合适</li>
 * </ul>
 */

/** 无状态 — 所有规则只依赖当前行的文本, 不跨行累积 */
type LogState = Record<never, never>

/** 行首形态: 栈帧 / 异常链 / 省略标记 —— 这些行整体是"上下文", 统一淡色 */
const CONTEXT_LINE = /^\s*(?:at\s|Caused by:|Suppressed:|\.\.\.\s+\d+\s+more\b)/

export const logStreamParser: StreamParser<LogState> = {
  name: 'stonelog',

  startState: () => ({}),

  token(stream) {
    // ① 上下文行: 在行首一次性吃掉整行, 近似出"整行淡色"的效果
    if (stream.sol() && CONTEXT_LINE.test(stream.string)) {
      stream.skipToEnd()
      return 'comment'
    }

    if (stream.eatSpace()) return null

    // ② 时间戳 — 四种常见形态, 顺序由具体到宽泛
    //    ISO-ish:  2026-09-16 13:52:53.123 / 2026-09-16T13:52:53,123
    if (stream.match(/\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}:\d{2}(?:[.,]\d{1,6})?/)) return 'meta'
    //    nginx:    [16/Sep/2026:13:52:53 +0800]
    if (stream.match(/\[\d{2}\/[A-Za-z]{3}\/\d{4}:\d{2}:\d{2}:\d{2}\s[+-]\d{4}\]/)) return 'meta'
    //    syslog:   Sep 16 13:52:53
    if (stream.match(/[A-Z][a-z]{2}\s+\d{1,2}\s\d{2}:\d{2}:\d{2}/)) return 'meta'
    //    纯时间:   13:52:53(.123)
    if (stream.match(/\d{2}:\d{2}:\d{2}(?:[.,]\d{1,6})?/)) return 'meta'

    // ③ 日志级别 — <b>大小写敏感</b>: 级别约定俗成写大写, 大小写不敏感会把正文里的
    //    "info" / "error" 这类普通词也染上色 (日志正文里它们出现的频率并不低)
    if (stream.match(/(?:ERROR|FATAL|SEVERE|CRITICAL|PANIC|EMERG|ALERT)\b/)) return 'invalid'
    if (stream.match(/(?:WARN|WARNING)\b/)) return 'string.special'
    if (stream.match(/(?:INFO|NOTICE)\b/)) return 'className'
    if (stream.match(/(?:DEBUG|TRACE|FINE|FINER|FINEST|VERBOSE)\b/)) return 'comment'

    // ④ [main] / [qtp1234] / [c.c.stone.Plus] — 线程名与 logger 名
    //    (nginx 那种方括号时间戳已在 ② 被吃掉, 走不到这里)
    if (stream.match(/\[[A-Za-z0-9_.:$-]{1,64}\]/)) return 'variableName.definition'

    // ⑤ IP[:端口] 必须在普通数字之前, 否则会被拆成四段数字
    if (stream.match(/\d{1,3}(?:\.\d{1,3}){3}(?::\d+)?/)) return 'literal'
    // 数字 / 耗时 (HTTP 状态码也走这条 — 同为数字, 统一绿色即可)
    if (stream.match(/\d+(?:\.\d+)?/)) return 'literal'

    // ⑥ HTTP 方法 (nginx access log 里若没被引号串整体吃掉时会走到)
    if (stream.match(/(?:GET|POST|PUT|DELETE|PATCH|HEAD|OPTIONS)\b/)) return 'keyword'

    // ⑦ 引号串整体着色 — access log 里"哪些是一个字段"的分组感比字段内部再分色更重要
    if (stream.match(/"(?:[^"\\]|\\.)*"/)) return 'string'

    // ⑧ 兜底: 必须消费一个字符, 否则 StreamLanguage 会陷入死循环
    stream.next()
    return null
  }
}
