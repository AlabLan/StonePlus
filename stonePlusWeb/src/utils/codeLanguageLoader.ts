/**
 * CodeMirror 语言包动态加载 — 按 {@link LanguageId} 拉对应语言扩展.
 *
 * <p>全部 dynamic import: 语言包不进首屏 bundle, 打开编辑器用到哪个拉哪个
 * (SPEC §7.3 预算: 增量 gzip ~50KB 量级). legacy-modes 的 StreamParser 包一层
 * {@code StreamLanguage.define} 统一成 LanguageSupport.
 */
import { StreamLanguage } from '@codemirror/language'
import type { Extension } from '@codemirror/state'
import type { LanguageId } from '@/utils/codeLanguage'

/** 加载语言扩展; plain / 加载失败返回 null (编辑器回退纯文本, 不阻塞) */
export async function loadLanguageExtension(id: LanguageId): Promise<Extension | null> {
  try {
    switch (id) {
      case 'json':
        return (await import('@codemirror/lang-json')).json()
      case 'yaml':
        return (await import('@codemirror/lang-yaml')).yaml()
      case 'python':
        return (await import('@codemirror/lang-python')).python()
      case 'xml':
        return (await import('@codemirror/lang-xml')).xml()
      case 'html':
        return (await import('@codemirror/lang-html')).html()
      case 'javascript':
        return (await import('@codemirror/lang-javascript')).javascript()
      case 'css':
        return (await import('@codemirror/lang-css')).css()
      case 'markdown':
        return (await import('@codemirror/lang-markdown')).markdown()
      case 'java':
        return (await import('@codemirror/lang-java')).java()
      case 'sql':
        return (await import('@codemirror/lang-sql')).sql()
      case 'cpp':
        return (await import('@codemirror/lang-cpp')).cpp()
      case 'shell':
        return StreamLanguage.define((await import('@codemirror/legacy-modes/mode/shell')).shell)
      case 'nginx':
        return StreamLanguage.define((await import('@codemirror/legacy-modes/mode/nginx')).nginx)
      case 'properties':
        return StreamLanguage.define(
          (await import('@codemirror/legacy-modes/mode/properties')).properties
        )
      case 'dockerfile':
        return StreamLanguage.define(
          (await import('@codemirror/legacy-modes/mode/dockerfile')).dockerFile
        )
      case 'toml':
        return StreamLanguage.define((await import('@codemirror/legacy-modes/mode/toml')).toml)
      case 'go':
        return StreamLanguage.define((await import('@codemirror/legacy-modes/mode/go')).go)
      case 'log':
        // 日志高亮是自己写的行式 tokenizer (utils/logMode) — 同样动态 import, 不进首屏
        return StreamLanguage.define((await import('@/utils/logMode')).logStreamParser)
      case 'plain':
      case 'auto':
      default:
        return null
    }
  } catch {
    // 语言包加载失败 — 回退纯文本, 编辑功能不受影响
    return null
  }
}
