import { describe, expect, it } from 'vitest'
import {
  detectLanguageId,
  fileExtension,
  LANGUAGE_OPTIONS,
  loadLanguageOverride,
  saveLanguageOverride
} from '@/utils/codeLanguage'

describe('fileExtension', () => {
  it('常规扩展名小写提取', () => {
    expect(fileExtension('/opt/app/application.YML')).toBe('yml')
    expect(fileExtension('nginx.conf')).toBe('conf')
    expect(fileExtension('app.tar.gz')).toBe('gz')
  })

  it('无扩展名 / 点开头 / 尾点返回文件名本身', () => {
    expect(fileExtension('Dockerfile')).toBe('dockerfile')
    expect(fileExtension('Makefile')).toBe('makefile')
    expect(fileExtension('.gitignore')).toBe('.gitignore')
    expect(fileExtension('readme.')).toBe('readme')
  })
})

describe('detectLanguageId', () => {
  it('运维高频配置映射', () => {
    expect(detectLanguageId('application.yml')).toBe('yaml')
    expect(detectLanguageId('/etc/nginx/nginx.conf')).toBe('properties')
    expect(detectLanguageId('deploy.sh')).toBe('shell')
    expect(detectLanguageId('app.settings.json')).toBe('json')
    expect(detectLanguageId('myapp.service')).toBe('properties')
    expect(detectLanguageId('Dockerfile')).toBe('dockerfile')
    expect(detectLanguageId('main.go')).toBe('go')
    expect(detectLanguageId('docker-compose.yaml')).toBe('yaml')
  })

  it('日志扩展名映射 (V13.4)', () => {
    expect(detectLanguageId('/opt/app/logs/app.log')).toBe('log')
    expect(detectLanguageId('/var/log/nginx/access.log')).toBe('log')
    expect(detectLanguageId('nohup.out')).toBe('log')
    expect(detectLanguageId('catalina.out')).toBe('log')
    expect(detectLanguageId('service.trace')).toBe('log')
  })

  /**
   * 无扩展名的 /var/log/messages / syslog 刻意<b>不做路径推断</b> —— detectLanguageId 保持
   * "只看扩展名"的单一语义, 免得给"这个 .conf 为什么被当成日志"这类问题埋坑;
   * 那种文件用户在下拉里手动选一次「日志」就会按扩展名记住 (选择器有「日志」这一项).
   */
  it('无扩展名的日志文件仍回退纯文本', () => {
    expect(detectLanguageId('/var/log/messages')).toBe('plain')
    expect(detectLanguageId('/var/log/syslog')).toBe('plain')
  })

  it('不认识的扩展名回退纯文本 (不猜错)', () => {
    expect(detectLanguageId('data.bin')).toBe('plain')
    expect(detectLanguageId('noextfile')).toBe('plain')
  })
})

describe('LANGUAGE_OPTIONS', () => {
  it('auto 恒在最前且每个 detect 结果都有对应选项', () => {
    expect(LANGUAGE_OPTIONS[0]?.id).toBe('auto')
    const ids = new Set(LANGUAGE_OPTIONS.map((o) => o.id))
    for (const sample of ['a.yml', 'b.json', 'c.sh', 'd.py', 'e.xml', 'f.html', 'g.js', 'h.css',
      'i.md', 'j.java', 'k.sql', 'l.c', 'm.conf', 'Dockerfile', 'n.toml', 'o.go', 'p.log', 'q.out']) {
      expect(ids.has(detectLanguageId(sample))).toBe(true)
    }
  })
})

describe('语言覆盖记忆', () => {
  it('保存后可读回, 选 auto 清除', () => {
    saveLanguageOverride('/opt/app/nginx.conf', 'nginx')
    expect(loadLanguageOverride('nginx.conf')).toBe('nginx')
    saveLanguageOverride('nginx.conf', 'auto')
    expect(loadLanguageOverride('nginx.conf')).toBeNull()
  })

  it('非法存储值 (脏数据) 视为无覆盖', () => {
    localStorage.setItem('file-lang-override:conf', 'not-a-language')
    expect(loadLanguageOverride('x.conf')).toBeNull()
    localStorage.removeItem('file-lang-override:conf')
  })
})
