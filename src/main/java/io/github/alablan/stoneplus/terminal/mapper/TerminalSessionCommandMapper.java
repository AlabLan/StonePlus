package io.github.alablan.stoneplus.terminal.mapper;

import io.github.alablan.stoneplus.terminal.entity.TerminalSessionCommand;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * WebShell 命令审计 Mapper.
 *
 * @author Yanglf
 */
@Mapper
public interface TerminalSessionCommandMapper extends BaseMapper<TerminalSessionCommand> {
}
