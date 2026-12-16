package io.github.alablan.stoneplus.release.option;

import io.github.alablan.stoneplus.option.api.OptionProvider;
import io.github.alablan.stoneplus.option.api.OptionQuery;
import io.github.alablan.stoneplus.option.dto.OptionItemVO;
import io.github.alablan.stoneplus.release.entity.ReleaseArtifact;
import io.github.alablan.stoneplus.release.mapper.ReleaseArtifactMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 引用数据通道 - 发版制品包下拉 (type=release-artifact, SPEC_RELEASE_ROLLBACK_V2 §9):
 * 发布向导①选包 / 制品库页签引用回填.
 * <p>
 * 过滤器: {@code serviceId} (精确, 向导选完服务集后必带) / {@code keyword}.
 * keyword 模糊匹配版本号 (忽略大小写). 排序按创建时间倒序 — 最近入库优先.
 * <p>
 * <b>影子/DRAFT 照常产出</b> (attrs.source / attrs.status 可辨): 台账引用
 * 回填与「回退目标」展示需要影子; 「不可选来发版」(30_170/30_174) 是前端禁选 +
 * 后端双重校验, 不是通道层过滤.
 * <p>
 * attrs 白名单 fail-closed: source / status / fileCount — v2 包模型 sha256 逐文件存于
 * manifest, 顶层不再有该属性; fileCount 供「文件数」展示.
 *
 * @author Yanglf
 */
@Component
@RequiredArgsConstructor
public class ReleaseArtifactOptionProvider implements OptionProvider {

    private final ReleaseArtifactMapper artifactMapper;

    @Override
    public String type() {
        return "release-artifact";
    }

    @Override
    public Set<String> supportedFilters() {
        return Set.of("serviceId", "keyword");
    }

    @Override
    public String keywordHint() {
        return "版本号模糊匹配";
    }

    @Override
    public Object query(OptionQuery q) {
        List<ReleaseArtifact> base = artifactMapper.selectList(new LambdaQueryWrapper<ReleaseArtifact>()
                .eq(q.filters().get("serviceId") != null && !q.filters().get("serviceId").isBlank(),
                        ReleaseArtifact::getServiceId, q.filters().get("serviceId"))
                .orderByDesc(ReleaseArtifact::getCreateTime)
                .orderByDesc(ReleaseArtifact::getId));
        if (!q.ids().isEmpty()) {
            Set<String> idSet = new HashSet<>(q.ids());
            base = base.stream().filter(a -> idSet.contains(a.getId())).toList();
            return OptionQuery.shape(toItems(base), q);
        }
        String keyword = q.keyword() == null ? null : q.keyword().trim().toLowerCase();
        if (keyword != null && !keyword.isEmpty()) {
            base = base.stream()
                    .filter(a -> containsCi(a.getArtifactVersion(), keyword))
                    .toList();
        }
        return OptionQuery.shape(toItems(base), q);
    }

    /**
     * 逐字段显式构造 (白名单 fail-closed): label=版本号 (DRAFT 显示「未定稿」),
     * subLabel = 文件数 · 总大小 (影子 → 来源名); source/status/fileCount 未填则键不出现.
     */
    private static List<OptionItemVO> toItems(List<ReleaseArtifact> artifacts) {
        List<OptionItemVO> items = new ArrayList<>(artifacts.size());
        for (ReleaseArtifact a : artifacts) {
            Map<String, Object> attrs = new LinkedHashMap<>(4, 1.0f);
            if (a.getSource() != null) {
                attrs.put("source", a.getSource().getCode());
            }
            if (a.getStatus() != null) {
                attrs.put("status", a.getStatus().name());
            }
            if (a.getFileCount() != null) {
                attrs.put("fileCount", a.getFileCount());
            }
            items.add(new OptionItemVO(a.getId(), label(a), subLabel(a), null, attrs));
        }
        return items;
    }

    private static String label(ReleaseArtifact a) {
        return a.getArtifactVersion() != null ? a.getArtifactVersion() : "未定稿包";
    }

    private static String subLabel(ReleaseArtifact a) {
        if (a.getStorePath() == null) {
            return a.getRemark() != null && !a.getRemark().isBlank() ? a.getRemark() : "存量";
        }
        int files = a.getFileCount() == null ? 0 : a.getFileCount();
        String size = a.getTotalSize() == null ? "" : " · " + humanSize(a.getTotalSize());
        return files + " 个文件" + size;
    }

    /** 大小人性化 (KB/MB/GB 一位小数; 与前端展示口径解耦的下限保障). */
    private static String humanSize(long bytes) {
        if (bytes < 1024) {
            return bytes + "B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.1fKB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format("%.1fMB", mb);
        }
        return String.format("%.1fGB", mb / 1024.0);
    }

    private static boolean containsCi(String value, String loweredKeyword) {
        return value != null && value.toLowerCase().contains(loweredKeyword);
    }
}
