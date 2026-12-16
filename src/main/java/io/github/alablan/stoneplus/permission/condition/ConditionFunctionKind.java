package io.github.alablan.stoneplus.permission.condition;

/**
 * 条件函数白名单 (FunctionCall 节点, 与 Aviator 侧注册函数同名).
 *
 * @author Yanglf
 */
public enum ConditionFunctionKind {

    /** ipMatch(attr, cidr) — 单函数, a=CIDR 或精确 IP, b 不用. */
    IP_MATCH("ipMatch", "ipMatch(attr, cidr)", "IP 网段匹配 (CIDR 或精确 IP)", 1),
    /** timeBetween(attr, start, end) — attr 为 epoch 毫秒或 ISO 字符串, a/b 为 HH:mm[:ss], 支持跨零点. */
    TIME_BETWEEN("timeBetween", "timeBetween(attr, start, end)", "当日时间窗 (HH:mm[:ss], 跨零点首尾相接)", 2),
    /** dateBetween(attr, start, end) — a/b 为 ISO 日期或日期时间, 闭区间. */
    DATE_BETWEEN("dateBetween", "dateBetween(attr, start, end)", "日期区间 (yyyy-MM-dd 或 ISO 日期时间, 闭区间)", 2);

    private final String aviatorName;
    private final String signature;
    private final String description;
    private final int valueArgCount;

    ConditionFunctionKind(String aviatorName, String signature, String description, int valueArgCount) {
        this.aviatorName = aviatorName;
        this.signature = signature;
        this.description = description;
        this.valueArgCount = valueArgCount;
    }

    public String aviatorName() {
        return aviatorName;
    }

    public String signature() {
        return signature;
    }

    public String description() {
        return description;
    }

    public int valueArgCount() {
        return valueArgCount;
    }
}
