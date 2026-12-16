package io.github.alablan.stoneplus.common.base;

import com.baomidou.mybatisplus.core.metadata.IPage;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 分页结果封装, record 类型, 不可变.
 * <p>
 * 适配 MyBatis-Plus 的 {@link IPage} 同时保持响应层与持久层解耦.
 *
 * @param <T> 数据项类型
 * @author Yanglf
 */
public record PageResult<T>(
        long total,
        long current,
        long size,
        long pages,
        List<T> records
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static <T> PageResult<T> empty() {
        return new PageResult<>(0L, 1L, 10L, 0L, Collections.emptyList());
    }

    public static <T> PageResult<T> of(IPage<T> page) {
        return new PageResult<>(
                page.getTotal(),
                page.getCurrent(),
                page.getSize(),
                page.getPages(),
                page.getRecords()
        );
    }

    public static <S, T> PageResult<T> of(IPage<S> page, Function<S, T> mapper) {
        List<T> records = page.getRecords().stream()
                .map(mapper)
                .collect(Collectors.toList());
        return new PageResult<>(
                page.getTotal(),
                page.getCurrent(),
                page.getSize(),
                page.getPages(),
                records
        );
    }

    public boolean isEmpty() {
        return records == null || records.isEmpty();
    }

    /** 转换 records 元素类型, 其他字段 (total/current/size/pages) 保持 */
    public <R> PageResult<R> map(Function<T, R> mapper) {
        List<R> mapped = records == null ? Collections.emptyList()
                : records.stream().map(mapper).collect(Collectors.toList());
        return new PageResult<>(total, current, size, pages, mapped);
    }
}
