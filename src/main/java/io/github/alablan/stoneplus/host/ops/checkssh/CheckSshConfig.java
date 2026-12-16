package io.github.alablan.stoneplus.host.ops.checkssh;

import io.github.alablan.stoneplus.host.ops.AccountSshConfig;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serial;

/**
 * SSH 检查 Operation 配置.
 * <p>
 * 继承 {@link AccountSshConfig} 公共基类, 三态解析契约见基类 javadoc.
 * 本类无额外字段 (或仅放 op 特有字段).
 *
 * @author Yanglf
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
public class CheckSshConfig extends AccountSshConfig {

    @Serial
    private static final long serialVersionUID = 1L;
}
