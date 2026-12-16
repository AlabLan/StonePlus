package io.github.alablan.stoneplus.host.ops.changepassword;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 新密码生成器 (SPEC_CHANGE_PASSWORD D1 / §5 §generate).
 * <p>
 * <b>无状态、服务端生成、不落库</b>: 生成的明文只在响应体里回给前端填进输入框, 用户确认后
 * 才随改密请求回到服务端 (那时才加密进 config). 因此本服务不持有任何密码状态, 也不需要
 * "生成记录".
 * <h2>两条硬约束</h2>
 * <ol>
 *   <li><b>出场自校验</b>: 每个密码在返回前必须通过 {@link PasswordPolicy#validate} —
 *       否则"一键生成"会变成"一键产出 400", 批量场景下整批报废. 校验不过就重掷
 *       (理论不发生, 是防将来改字符集时忘了同步规则的回归保险)</li>
 *   <li><b>不含易混字符</b>: 生成器排除 {@link PasswordPolicy#AMBIGUOUS_CHARS} — 改密后的
 *       密码常常要靠人工抄写/念读核对. 注意这是<b>生成器偏好</b>而非策略禁止: 用户手输
 *       {@code O0oIl1} 完全合法</li>
 * </ol>
 *
 * @author Yanglf
 */
@Slf4j
@Service
public class PasswordGeneratorService {

    /** 生成长度 — 策略下限 + 4, 兼顾可读性与强度 (跟随策略变动, 不写死数字) */
    private static final int GENERATED_LENGTH = PasswordPolicy.MIN_LENGTH + 4;

    /**
     * 单次生成的<b>硬顶</b> (防滥用).
     * <p>
     * 这是<b>单次请求</b>的上限, 不是"一共能生成多少密码"的上限: 需要更多时应<b>分批请求</b>
     * (向导已按此实现). 否则超出的部分会被静默截断 —— 调用方按索引取值会拿到空串,
     * 而界面上只表现为"后面几行还是空的", 查不出原因.
     */
    public static final int MAX_COUNT = 500;

    /** 单次重掷上限 — 防字符集被改坏后死循环 */
    private static final int MAX_ATTEMPTS = 20;

    /**
     * 四类字符池 —— 由原始字符集<b>减去</b> {@link PasswordPolicy#AMBIGUOUS_CHARS} 与
     * {@link PasswordPolicy#FORBIDDEN_CHAR} 派生, 而不是各写一份"手工去掉了谁"的字面量.
     * <p>
     * 为什么必须派生: 手工池与策略常量是两份真相, 改常量时没人会记得同步四个池 ——
     * 而下面的 {@link #pool} 让改动自动生效. (此前正是手工池: 常量 {@code O0oIl1} 声明了
     * 却零引用, javadoc 声称"排除它"而实现是手写排除, 两边随时可能漂移.)
     * <p>
     * 符号池原始串里刻意没有 {@code :} 与空白 —— 但即便将来加进来, {@link #pool} 也会滤掉.
     */
    private static final String UPPER = pool("ABCDEFGHIJKLMNOPQRSTUVWXYZ");
    private static final String LOWER = pool("abcdefghijklmnopqrstuvwxyz");
    private static final String DIGIT = pool("0123456789");
    private static final String SYMBOL = pool("!@#$%^&*()-_=+[]{};,.?/");

    private static final String ALL = UPPER + LOWER + DIGIT + SYMBOL;

    private final SecureRandom random = new SecureRandom();

    /**
     * 生成 {@code count} 个互不相同的密码.
     *
     * @param count 数量 (≤0 时按 1 处理; 上限 {@value #MAX_COUNT})
     * @return 明文密码列表 (保证每个都通过 {@link PasswordPolicy#validate})
     */
    public List<String> generate(int count) {
        int n = count <= 0 ? 1 : Math.min(count, MAX_COUNT);
        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            String candidate = null;
            for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
                String pwd = generateOne();
                if (PasswordPolicy.validate(pwd) == null) {
                    candidate = pwd;
                    break;
                }
            }
            if (candidate == null) {
                // 理论不可达: 生成规则与策略同源. 走到这里说明有人改了字符集/长度而没同步策略,
                // 属于代码缺陷而非用户输入问题 —— 抛异常比返回一个"必然被拒"的密码诚实.
                throw new IllegalStateException(
                        "密码生成器无法产出满足 PasswordPolicy 的密码, 请检查字符集与策略是否同步");
            }
            out.add(candidate);
        }
        return out;
    }

    /**
     * 生成单个密码: 四类各取 1 个保底 → 余位从全池随机 → 打散.
     * <p>
     * 先各取 1 个保底再打散 (而不是纯随机后校验) 是为了<b>确定性满足</b>四类字符要求,
     * 让重掷成为兜底而非常态.
     */
    private String generateOne() {
        List<Character> chars = new ArrayList<>(GENERATED_LENGTH);
        chars.add(pick(UPPER));
        chars.add(pick(LOWER));
        chars.add(pick(DIGIT));
        chars.add(pick(SYMBOL));
        for (int i = chars.size(); i < GENERATED_LENGTH; i++) {
            chars.add(pick(ALL));
        }
        Collections.shuffle(chars, random);
        StringBuilder sb = new StringBuilder(GENERATED_LENGTH);
        for (char c : chars) {
            sb.append(c);
        }
        return sb.toString();
    }

    /**
     * 剔除易混字符 / 协议禁用字符 / 空白后的可用池.
     * <p>
     * 空池会让 {@link #pick} 抛 {@code StringIndexOutOfBoundsException}, 症状是"生成随机崩"
     * 而不是"配置错了" —— 所以在这里就把话说清楚.
     */
    private static String pool(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (PasswordPolicy.AMBIGUOUS_CHARS.indexOf(c) >= 0) continue;
            if (c == PasswordPolicy.FORBIDDEN_CHAR) continue;
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) continue;
            sb.append(c);
        }
        if (sb.length() == 0) {
            throw new IllegalStateException("密码字符池为空, 请检查排除集: raw=" + raw);
        }
        return sb.toString();
    }

    private char pick(String pool) {
        return pool.charAt(random.nextInt(pool.length()));
    }
}
