package com.quotax.identity;

import java.time.Instant;
import java.util.List;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface IdentityMapper {
    record App(String id, String name, Instant createdAt) {}
    record Key(String id, String keyPrefix, Instant createdAt, Instant revokedAt) {}

    @Select("SELECT id, name, created_at AS createdAt FROM application ORDER BY created_at DESC, id DESC")
    List<App> apps();

    @Select("SELECT id, name, created_at AS createdAt FROM application WHERE id = #{id}")
    App app(String id);

    @Insert("INSERT INTO application (id, name) VALUES (#{id}, #{name})")
    void insertApp(String id, String name);

    @Select("""
            SELECT id, key_prefix AS keyPrefix, created_at AS createdAt, revoked_at AS revokedAt
            FROM api_key WHERE application_id = #{appId} ORDER BY created_at DESC, id DESC
            """)
    List<Key> keys(String appId);

    @Insert("""
            INSERT INTO api_key (id, application_id, digest, key_prefix)
            VALUES (#{id}, #{appId}, #{digest}, #{prefix})
            """)
    void insertKey(String id, String appId, String digest, String prefix);

    @Select("SELECT count(*) FROM api_key WHERE application_id = #{appId} AND id = #{id}")
    int keyExists(String appId, String id);

    @Update("""
            UPDATE api_key SET revoked_at = CURRENT_TIMESTAMP(6)
            WHERE application_id = #{appId} AND id = #{id} AND revoked_at IS NULL
            """)
    void revokeKey(String appId, String id);

    @Select("SELECT application_id FROM api_key WHERE digest = #{digest} AND revoked_at IS NULL")
    String activeApplication(String digest);
}
