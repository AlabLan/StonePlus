import type { Directive, DirectiveBinding } from 'vue'
import { useAuthStore } from '@/stores/auth'

/**
 * v-permission — 权限点指令 (SPEC_PERMISSION_SYSTEM §6.4).
 *
 * <p>用法:
 * <ul>
 *   <li>{@code v-permission="'account:password:view'"} — 无权限时挂载期直接移除元素</li>
 *   <li>{@code v-permission:any="['account:password:view', 'account:export']"} — any 模式, 命中任一即保留</li>
 * </ul>
 *
 * <p>语义说明:
 * <ul>
 *   <li>判定走 {@code authStore.hasPermission}, 无特殊角色特判 (ADMIN 万能由后端继承链保证)</li>
 *   <li>只在 mounted 时判定一次并移除 — 不随 permissions 变化重新插入;
 *       权限集由登录 / /auth/me 固定下发, 会话期内不变, 足够覆盖现有场景</li>
 *   <li>本指令只做展示层裁剪, 不是安全边界 — 后端每个请求独立复核</li>
 * </ul>
 */
export const vPermission: Directive<HTMLElement, string | string[]> = {
  mounted(el, binding: DirectiveBinding<string | string[]>) {
    const auth = useAuthStore()
    if (!checkPermission(binding, (perm) => auth.hasPermission(perm))) {
      el.parentNode?.removeChild(el)
    }
  }
}

/**
 * 指令判定纯函数 — 独立导出便于单测.
 *
 * @param binding 指令 binding (value + arg)
 * @param hasPermission 权限点判定器
 */
export function checkPermission(
  binding: Pick<DirectiveBinding<string | string[]>, 'value' | 'arg'>,
  hasPermission: (perm: string) => boolean
): boolean {
  const { value, arg } = binding
  if (arg === 'any') {
    const list = Array.isArray(value) ? value : [value]
    return list.some((perm) => typeof perm === 'string' && hasPermission(perm))
  }
  return typeof value === 'string' && hasPermission(value)
}
