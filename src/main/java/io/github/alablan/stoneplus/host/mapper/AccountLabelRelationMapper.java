package io.github.alablan.stoneplus.host.mapper;

import io.github.alablan.stoneplus.host.entity.AccountLabelRelation;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface AccountLabelRelationMapper extends BaseMapper<AccountLabelRelation> {

    @Select("SELECT label_id FROM account_label_relation WHERE account_id = #{accountId}")
    List<String> selectLabelIdsByAccountId(@Param("accountId") String accountId);

    @Select("SELECT account_id FROM account_label_relation WHERE label_id = #{labelId}")
    List<String> selectAccountIdsByLabelId(@Param("labelId") String labelId);

    @Select("SELECT COUNT(*) FROM account_label_relation WHERE label_id = #{labelId}")
    long countByLabelId(@Param("labelId") String labelId);

    @Insert("""
            <script>
            INSERT INTO account_label_relation (id, account_id, label_id, create_time) VALUES
            <foreach collection="list" item="r" separator=",">
                (#{r.id}, #{r.accountId}, #{r.labelId}, #{r.createTime})
            </foreach>
            </script>
            """)
    int batchInsert(@Param("list") List<AccountLabelRelation> list);

    @Delete("DELETE FROM account_label_relation WHERE account_id = #{accountId}")
    int deleteByAccountId(@Param("accountId") String accountId);

    @Delete("""
            <script>
            DELETE FROM account_label_relation WHERE account_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    int deleteByAccountIds(@Param("list") List<String> accountIds);

    @Delete("DELETE FROM account_label_relation WHERE label_id = #{labelId}")
    int deleteByLabelId(@Param("labelId") String labelId);

    @Select("""
            <script>
            SELECT account_id, label_id FROM account_label_relation WHERE account_id IN
            <foreach collection="list" item="id" open="(" separator="," close=")">
                #{id}
            </foreach>
            </script>
            """)
    List<AccountLabelRelation> selectByAccountIds(@Param("list") List<String> accountIds);
}
