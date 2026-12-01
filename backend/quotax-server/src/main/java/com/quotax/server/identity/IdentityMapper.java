package com.quotax.server.identity;

import java.util.List;

import com.quotax.pojo.entity.ApiKeyEntity;
import com.quotax.pojo.entity.ApplicationEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface IdentityMapper {
    // 按创建时间倒序查询应用。
    @Select("SELECT id, name, created_at AS createdAt FROM application ORDER BY created_at DESC, id DESC")
    List<ApplicationEntity> apps();

    // 按应用编号读取应用信息。
    @Select("SELECT id, name, created_at AS createdAt FROM application WHERE id = #{id}")
    ApplicationEntity app(String id);

    // 保存新应用的编号和名称。
    @Insert("INSERT INTO application (id, name) VALUES (#{id}, #{name})")
    void insertApp(String id, String name);

    // 查询指定应用的 Key 前缀、创建时间和吊销时间。
    @Select("""
            SELECT id, key_prefix AS keyPrefix, created_at AS createdAt, revoked_at AS revokedAt
            FROM api_key WHERE application_id = #{appId} ORDER BY created_at DESC, id DESC
            """)
    List<ApiKeyEntity> keys(String appId);

    // 保存新 Key 的摘要、可展示前缀和所属应用。
    @Insert("""
            INSERT INTO api_key (id, application_id, digest, key_prefix)
            VALUES (#{id}, #{appId}, #{digest}, #{prefix})
            """)
    void insertKey(String id, String appId, String digest, String prefix);

    // 检查指定 Key 是否属于该应用。
    @Select("SELECT count(*) FROM api_key WHERE application_id = #{appId} AND id = #{id}")
    int keyExists(String appId, String id);

    // 为指定应用下尚未吊销的 Key 写入吊销时间。
    @Update("""
            UPDATE api_key SET revoked_at = CURRENT_TIMESTAMP(6)
            WHERE application_id = #{appId} AND id = #{id} AND revoked_at IS NULL
            """)
    void revokeKey(String appId, String id);

    // 按摘要查找有效 Key 绑定的应用编号。
    @Select("SELECT application_id FROM api_key WHERE digest = #{digest} AND revoked_at IS NULL")
    String activeApplication(String digest);
}
