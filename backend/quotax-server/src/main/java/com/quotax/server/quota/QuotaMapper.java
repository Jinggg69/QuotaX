package com.quotax.server.quota;

import com.quotax.pojo.entity.QuotaAccountEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface QuotaMapper {
    // 按账户 ID 读取额度账户及其余额版本。
    @Select("SELECT id, available, held, version FROM quota_account WHERE id = #{id}")
    QuotaAccountEntity findById(@Param("id") int id);
}
