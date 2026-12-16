package io.github.alablan.stoneplus.schedule;

import io.github.alablan.stoneplus.common.exception.BusinessException;
import io.github.alablan.stoneplus.common.util.JsonUtils;
import io.github.alablan.stoneplus.schedule.dto.TargetFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link TargetFilter} 单元测试: Jackson 三态 round-trip + 紧凑构造器非法输入校验.
 *
 * @author Yanglf
 */
class TargetFilterTest {

    @Test
    @DisplayName("ALL 两态 JSON round-trip")
    void allRoundTrip() {
        TargetFilter filter = TargetFilter.all();
        String json = JsonUtils.toJson(filter);
        TargetFilter parsed = JsonUtils.fromJson(json, TargetFilter.class);
        assertThat(parsed).isNotNull();
        assertThat(parsed.mode()).isEqualTo(TargetFilter.TargetMode.ALL);
        // ALL 模式 ids 应忽略
        assertThat(parsed.ids()).isNull();
    }

    @Test
    @DisplayName("SPECIFY 两态 JSON round-trip (ids 保序)")
    void specifyRoundTrip() {
        TargetFilter filter = TargetFilter.specify(List.of("acc-1", "acc-2"));
        TargetFilter parsed = JsonUtils.fromJson(JsonUtils.toJson(filter), TargetFilter.class);
        assertThat(parsed.mode()).isEqualTo(TargetFilter.TargetMode.SPECIFY);
        assertThat(parsed.ids()).containsExactly("acc-1", "acc-2");
    }

    @Test
    @DisplayName("非法输入: SPECIFY 空 ids -> BusinessException")
    void specifyEmptyIdsRejected() {
        assertThatThrownBy(() -> new TargetFilter(TargetFilter.TargetMode.SPECIFY, List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ids 不能为空");
    }

    @Test
    @DisplayName("非法输入: SPECIFY null ids -> BusinessException")
    void specifyNullIdsRejected() {
        assertThatThrownBy(() -> new TargetFilter(TargetFilter.TargetMode.SPECIFY, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("ids 不能为空");
    }

    @Test
    @DisplayName("非法输入: null mode -> BusinessException")
    void nullModeRejected() {
        assertThatThrownBy(() -> new TargetFilter(null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("mode 必填");
    }

    @Test
    @DisplayName("脏 JSON (未知字段) 宽容解析: 忽略未知字段")
    void lenientJsonParsing() {
        // JsonUtils ObjectMapper 关闭 FAIL_ON_UNKNOWN_PROPERTIES, 旧版客户端多传字段不炸
        TargetFilter parsed = JsonUtils.fromJson("{\"mode\":\"ALL\",\"ids\":null,\"future\":1}", TargetFilter.class);
        assertThat(parsed).isNotNull();
        assertThat(parsed.mode()).isEqualTo(TargetFilter.TargetMode.ALL);
    }

    @Test
    @DisplayName("EXPIRING_WITHIN JSON round-trip (expireWithinDays 保真)")
    void expiringWithinRoundTrip() {
        TargetFilter filter = TargetFilter.expiringWithin(7);
        TargetFilter parsed = JsonUtils.fromJson(JsonUtils.toJson(filter), TargetFilter.class);
        assertThat(parsed.mode()).isEqualTo(TargetFilter.TargetMode.EXPIRING_WITHIN);
        assertThat(parsed.expireWithinDays()).isEqualTo(7);
        // 非对应态组件序列化为 null (record 组件全量输出)
        assertThat(parsed.ids()).isNull();
    }

    @Test
    @DisplayName("非法输入: EXPIRING_WITHIN 缺 expireWithinDays -> BusinessException")
    void expiringWithinNullDaysRejected() {
        assertThatThrownBy(() -> new TargetFilter(TargetFilter.TargetMode.EXPIRING_WITHIN, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("expireWithinDays 必填");
    }

    @Test
    @DisplayName("非法输入: EXPIRING_WITHIN days=0 -> BusinessException")
    void expiringWithinZeroDaysRejected() {
        assertThatThrownBy(() -> new TargetFilter(TargetFilter.TargetMode.EXPIRING_WITHIN, null, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("expireWithinDays 必填");
    }

    @Test
    @DisplayName("非法输入: EXPIRING_WITHIN days=366 超上限 -> BusinessException")
    void expiringWithinTooLargeRejected() {
        assertThatThrownBy(() -> new TargetFilter(TargetFilter.TargetMode.EXPIRING_WITHIN, null, 366))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("expireWithinDays 必填");
    }

    // ============== LABEL 模式 (V6) ==============

    @Test
    @DisplayName("LABEL JSON round-trip (labelIds 保真, 其他组件为 null)")
    void labelRoundTrip() {
        TargetFilter filter = TargetFilter.label(List.of("lb-1", "lb-2"));
        TargetFilter parsed = JsonUtils.fromJson(JsonUtils.toJson(filter), TargetFilter.class);
        assertThat(parsed.mode()).isEqualTo(TargetFilter.TargetMode.LABEL);
        assertThat(parsed.labelIds()).containsExactly("lb-1", "lb-2");
        assertThat(parsed.ids()).isNull();
        assertThat(parsed.expireWithinDays()).isNull();
    }

    @Test
    @DisplayName("非法输入: LABEL 空 labelIds -> BusinessException")
    void labelEmptyIdsRejected() {
        assertThatThrownBy(() -> new TargetFilter(TargetFilter.TargetMode.LABEL, null, null, List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("labelIds 不能为空");
    }

    @Test
    @DisplayName("非法输入: LABEL null labelIds -> BusinessException")
    void labelNullIdsRejected() {
        assertThatThrownBy(() -> new TargetFilter(TargetFilter.TargetMode.LABEL, null, null, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("labelIds 不能为空");
    }

    // ============== SERVICE_REFERENCED 模式 (SPEC_SERVICE_REFERENCED_ACCOUNTS) ==============

    @Test
    @DisplayName("SERVICE_REFERENCED 快捷构造 + JSON round-trip (无额外字段)")
    void serviceReferencedRoundTrip() {
        TargetFilter filter = TargetFilter.serviceReferenced();
        assertThat(filter.mode()).isEqualTo(TargetFilter.TargetMode.SERVICE_REFERENCED);
        String json = JsonUtils.toJson(filter);
        TargetFilter parsed = JsonUtils.fromJson(json, TargetFilter.class);
        assertThat(parsed).isNotNull();
        assertThat(parsed.mode()).isEqualTo(TargetFilter.TargetMode.SERVICE_REFERENCED);
        // 本模式无需额外字段, 其余组件序列化为 null
        assertThat(parsed.ids()).isNull();
        assertThat(parsed.labelIds()).isNull();
        assertThat(parsed.expireWithinDays()).isNull();
    }

    @Test
    @DisplayName("SERVICE_REFERENCED 两参构造亦合法 (不要求 ids)")
    void serviceReferencedTwoArgConstruct() {
        TargetFilter filter = new TargetFilter(TargetFilter.TargetMode.SERVICE_REFERENCED, null);
        assertThat(filter.mode()).isEqualTo(TargetFilter.TargetMode.SERVICE_REFERENCED);
    }

    @Test
    @DisplayName("老 JSON (无 labelIds 字段) 反序列化兼容: SPECIFY 模式不受影响")
    void legacyJsonStillParses() {
        // V5 时代落库的 JSON 无 labelIds 字段, 反序列化后 labelIds=null, SPECIFY 校验不受影响
        TargetFilter parsed = JsonUtils.fromJson(
                "{\"mode\":\"SPECIFY\",\"ids\":[\"acc-1\"]}", TargetFilter.class);
        assertThat(parsed.mode()).isEqualTo(TargetFilter.TargetMode.SPECIFY);
        assertThat(parsed.ids()).containsExactly("acc-1");
        assertThat(parsed.labelIds()).isNull();
    }
}
