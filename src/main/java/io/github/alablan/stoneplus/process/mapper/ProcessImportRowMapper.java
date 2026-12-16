package io.github.alablan.stoneplus.process.mapper;

import io.github.alablan.stoneplus.process.entity.ProcessImportRow;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ProcessImportRowMapper extends BaseMapper<ProcessImportRow> {

    /** 按行号升序返回某次导入的全部行结果 */
    @Select("SELECT * FROM process_import_row WHERE task_id = #{taskId} ORDER BY row_num ASC")
    List<ProcessImportRow> selectByTaskId(@Param("taskId") String taskId);
}
