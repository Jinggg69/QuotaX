package com.quotax.server.quota;

import java.time.LocalDate;
import java.util.List;

import com.quotax.pojo.entity.QuotaAccountEntity;
import com.quotax.pojo.entity.QuotaLedgerEntity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface QuotaMapper {
    String LEDGER_COLUMNS = """
            id, account_id AS accountId, app_id AS appId, reference_id AS reference, action,
            operator_name AS operatorName, reason, grant_points AS grantPoints,
            before_available AS beforeAvailable, before_held AS beforeHeld, before_version AS beforeVersion,
            after_available AS afterAvailable, after_held AS afterHeld, after_version AS afterVersion,
            charged_points AS chargedPoints, booked_at AS bookedAt, book_day AS bookDay
            """;

    // 按账户 ID 读取额度账户及其余额版本。
    @Select("SELECT id, available, held, version FROM quota_account WHERE id = #{id}")
    QuotaAccountEntity findById(@Param("id") int id);

    // 锁定账户行，串行处理共享账户的额度写入。
    @Select("SELECT id, available, held, version FROM quota_account WHERE id = #{id} FOR UPDATE")
    QuotaAccountEntity findByIdForUpdate(@Param("id") int id);

    // 读取操作号对应的最新已入账流水。
    @Select("SELECT " + LEDGER_COLUMNS + """
            FROM quota_ledger
            WHERE account_id = #{accountId} AND action = #{action} AND reference_id = #{reference}
            FOR UPDATE
            """)
    QuotaLedgerEntity findEntryForUpdate(@Param("accountId") int accountId, @Param("action") String action,
                                        @Param("reference") String reference);

    // 更新账户可用额度及版本。
    @Update("UPDATE quota_account SET available = #{available}, version = #{version} WHERE id = #{id}")
    void updateAvailable(@Param("id") int id, @Param("available") long available, @Param("version") long version);

    // 同时更新账户可用额度、冻结额度及版本。
    @Update("UPDATE quota_account SET available = #{available}, held = #{held}, version = #{version} WHERE id = #{id}")
    void updateBalance(@Param("id") int id, @Param("available") long available,
                       @Param("held") long held, @Param("version") long version);

    // 写入包含操作信息和余额快照的额度流水。
    @Insert("""
            INSERT INTO quota_ledger (
                id, account_id, app_id, reference_id, action, operator_name, reason, grant_points,
                before_available, before_held, before_version, after_available, after_held, after_version,
                charged_points, booked_at, book_day
            ) VALUES (
                #{id}, #{accountId}, #{appId,jdbcType=CHAR}, #{reference}, #{action},
                #{operatorName,jdbcType=VARCHAR}, #{reason,jdbcType=VARCHAR}, #{grantPoints,jdbcType=BIGINT},
                #{beforeAvailable}, #{beforeHeld}, #{beforeVersion}, #{afterAvailable}, #{afterHeld},
                #{afterVersion}, #{chargedPoints}, #{bookedAt}, #{bookDay}
            )
            """)
    void insertEntry(QuotaLedgerEntity entry);

    // 按可选的应用和入账日筛选流水，按入账时间和编号倒序返回。
    @Select("<script>SELECT " + LEDGER_COLUMNS + """
            FROM quota_ledger
            WHERE account_id = #{accountId}
            <if test="appId != null">AND app_id = #{appId}</if>
            <if test="bookDay != null">AND book_day = #{bookDay}</if>
            ORDER BY booked_at DESC, id DESC
            </script>
            """)
    List<QuotaLedgerEntity> findEntries(@Param("accountId") int accountId, @Param("appId") String appId,
                                       @Param("bookDay") LocalDate bookDay);
}
