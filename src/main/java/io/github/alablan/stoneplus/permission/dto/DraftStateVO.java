package io.github.alablan.stoneplus.permission.dto;

/**
 * 草稿写操作回执 (save / discard / restore 共用).
 *
 * @param draftToken  操作后的草稿乐观锁 token
 * @param policyCount 草稿 p 行数
 * @author Yanglf
 */
public record DraftStateVO(
        String draftToken,
        int policyCount
) {
}
