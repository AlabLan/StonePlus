package io.github.alablan.stoneplus.file.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SaveContentRequest Bean Validation 测试 — SPEC §4.6 + Review P0-1.
 * <p>
 * 覆盖关键必填字段: baselineMd5 缺失必须被挡在 Controller 之前, 防止前端
 * 绕过 CAS 校验直接保存 (后保存者静默覆盖前者 = 数据丢失).
 *
 * @author Yanglf
 */
class SaveContentRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        if (factory != null) {
            factory.close();
        }
    }

    private static SaveContentRequest valid() {
        return new SaveContentRequest(
                "host-1", "account-1", "HOST", null,
                "/opt/myapp/conf.yml", "new content", "utf-8", "LF",
                "abc123def456", false);
    }

    @Test
    void baselineMd5_mustNotBeBlank() {
        // 关键防绕过点: baselineMd5 缺失 / 空串 / 纯空白都应被 @NotBlank 拒绝
        SaveContentRequest missing = new SaveContentRequest(
                "host-1", "account-1", "HOST", null,
                "/opt/myapp/conf.yml", "content", "utf-8", "LF",
                null, false);
        SaveContentRequest empty = new SaveContentRequest(
                "host-1", "account-1", "HOST", null,
                "/opt/myapp/conf.yml", "content", "utf-8", "LF",
                "", false);
        SaveContentRequest blank = new SaveContentRequest(
                "host-1", "account-1", "HOST", null,
                "/opt/myapp/conf.yml", "content", "utf-8", "LF",
                "   ", false);

        assertThat(violationOn(missing, "baselineMd5")).isTrue();
        assertThat(violationOn(empty, "baselineMd5")).isTrue();
        assertThat(violationOn(blank, "baselineMd5")).isTrue();
    }

    @Test
    void baselineMd5_present_passesValidation() {
        Set<ConstraintViolation<SaveContentRequest>> violations = validator.validate(valid());
        assertThat(violations).extracting(v -> v.getPropertyPath().toString())
                .doesNotContain("baselineMd5");
    }

    @Test
    void otherFields_stillRequiredAsBefore() {
        // 防止 baselineMd5 加 @NotBlank 时漏掉其它字段
        SaveContentRequest bad = new SaveContentRequest(
                "", "account-1", "HOST", null,
                "", "", null, null,
                "abc", true);
        Set<ConstraintViolation<SaveContentRequest>> violations = validator.validate(bad);
        // hostId, path, content 必填
        assertThat(violations).extracting(v -> v.getPropertyPath().toString())
                .contains("hostId", "path", "content");
    }

    private static boolean violationOn(SaveContentRequest req, String field) {
        return validator.validate(req).stream()
                .anyMatch(v -> v.getPropertyPath().toString().equals(field));
    }
}
