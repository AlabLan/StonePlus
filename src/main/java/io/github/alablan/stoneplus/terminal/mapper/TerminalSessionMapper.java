package io.github.alablan.stoneplus.terminal.mapper;

import io.github.alablan.stoneplus.terminal.entity.TerminalSession;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * WebShell 会话审计 Mapper.
 *
 * @author Yanglf
 */
@Mapper
public interface TerminalSessionMapper extends BaseMapper<TerminalSession> {
}
