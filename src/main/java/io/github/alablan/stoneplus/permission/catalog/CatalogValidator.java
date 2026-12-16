package io.github.alablan.stoneplus.permission.catalog;

import io.github.alablan.stoneplus.permission.annotation.RequiresPermission;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 启动期目录校验 (SPEC_PERMISSION_SYSTEM §4 D5):
 * 扫描全部 {@code @RestController} 的类级/方法级 {@link RequiresPermission} 引用
 * ⊆ {@link PermissionCatalog}, 出现目录外编码直接启动失败 (防"注解写了目录里不存在的
 * 权限点 → 该接口对所有人永远 403"的静默死锁).
 *
 * @author Yanglf
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Order(0)
public class CatalogValidator implements ApplicationRunner {

    private final ApplicationContext applicationContext;

    @Override
    public void run(ApplicationArguments args) {
        Set<String> invalid = new LinkedHashSet<>();
        Set<String> referenced = new LinkedHashSet<>();
        String[] controllerBeans = applicationContext.getBeanNamesForAnnotation(RestController.class);
        for (String beanName : controllerBeans) {
            Class<?> type = ClassUtils.getUserClass(applicationContext.getType(beanName));
            RequiresPermission classLevel = type.getAnnotation(RequiresPermission.class);
            validateCode(classLevel, invalid, referenced);
            for (Method method : type.getDeclaredMethods()) {
                validateCode(method.getAnnotation(RequiresPermission.class), invalid, referenced);
            }
        }
        if (!invalid.isEmpty()) {
            throw new IllegalStateException(
                    "@RequiresPermission 引用了目录外权限点: " + invalid
                            + "; 请先在 PermissionCatalog 注册, 或修正注解编码");
        }
        log.info("[permission] 目录校验通过: {} 个权限点, {} 处注解引用",
                PermissionCatalog.all().size(), referenced.size());
    }

    private void validateCode(RequiresPermission annotation, Set<String> invalid, Set<String> referenced) {
        if (annotation == null) {
            return;
        }
        referenced.add(annotation.value());
        if (!PermissionCatalog.contains(annotation.value())) {
            invalid.add(annotation.value());
        }
    }

    /** 调试用: 全部注解引用集合. */
    public static String describe(Set<String> referenced) {
        return referenced.stream().sorted().collect(Collectors.joining(", "));
    }
}
