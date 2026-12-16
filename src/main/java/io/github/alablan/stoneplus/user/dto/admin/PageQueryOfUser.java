package io.github.alablan.stoneplus.user.dto.admin;

import io.github.alablan.stoneplus.user.entity.UserStatus;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

/**
 * 用户管理分页查询 (SPEC §4.3 GET /admin/users).
 * <p>
 * 独立 record 而非继承 {@code PageQuery} — Java record 不支持继承,
 * 但语义类似 (current/size + 过滤条件); 内置 {@link #toMybatisPage()} 转换.
 * <p>
 * {@code keyword} 模糊匹配 username / email / phone (OR 拼接).
 *
 * @author Yanglf
 */
public record PageQueryOfUser(
        Long current,
        Long size,
        String username,
        UserStatus status,
        String keyword
) {

    public PageQueryOfUser {
        if (current == null || current < 1) current = 1L;
        if (size == null || size < 1) size = 10L;
        if (size > 500) size = 500L;
    }

    public <T> Page<T> toMybatisPage() {
        return new Page<>(current, size);
    }
}