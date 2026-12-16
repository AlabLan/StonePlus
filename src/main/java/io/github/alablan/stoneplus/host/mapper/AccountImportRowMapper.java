package io.github.alablan.stoneplus.host.mapper;

import io.github.alablan.stoneplus.host.entity.AccountImportRow;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AccountImportRowMapper extends BaseMapper<AccountImportRow> {

    /** 按 task_id 列出所有行 (倒序按 row_num) */
    @Select("SELECT * FROM account_import_row WHERE task_id = #{taskId} ORDER BY row_num ASC")
    List<AccountImportRow> selectByTaskId(@Param("taskId") String taskId);
}