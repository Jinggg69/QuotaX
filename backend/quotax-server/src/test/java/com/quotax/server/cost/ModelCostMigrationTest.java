package com.quotax.server.cost;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_DB_PASSWORD", matches = ".+")
class ModelCostMigrationTest {
    // 将隔离库从 V6 逐步升级至 V12，保留账务和预警且不补发历史通知。
    @Test
    void upgradeFromV6() {
        String database = "quotax_test_" + UUID.randomUUID().toString().replace("-", "");
        int port = Integer.parseInt(System.getenv().getOrDefault("QUOTAX_TEST_DB_PORT", "3306"));
        var source = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + port + "/" + database
                + "?createDatabaseIfNotExist=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true",
                "quotax_test", System.getenv("QUOTAX_TEST_DB_PASSWORD"));
        var jdbc = new JdbcTemplate(source);
        try {
            Flyway.configure().dataSource(source).target("6").load().migrate();
            jdbc.update("UPDATE quota_account SET available=100, held=10, version=1 WHERE id=1");
            jdbc.update("""
                    INSERT INTO quota_ledger (id,account_id,reference_id,action,before_available,before_held,
                        before_version,after_available,after_held,after_version,charged_points,booked_at,book_day)
                    VALUES (UUID(),1,'historical','RESERVE',110,0,0,100,10,1,0,now(),current_date)
                    """);
            jdbc.update("INSERT INTO daily_statement(book_day,status,generated_at) VALUES (current_date,'DRAFT',now())");
            var account = jdbc.queryForMap("SELECT * FROM quota_account");
            var ledger = jdbc.queryForMap("SELECT * FROM quota_ledger");
            var statement = jdbc.queryForMap("SELECT * FROM daily_statement");
            Flyway.configure().dataSource(source).target("7").load().migrate();
            var prices = jdbc.queryForList("SELECT * FROM model_price ORDER BY model_name");
            Flyway.configure().dataSource(source).target("8").load().migrate();
            Flyway.configure().dataSource(source).target("9").load().migrate();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cost_budget WHERE enabled", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cost_alert", Integer.class)).isZero();
            jdbc.update("INSERT INTO cost_budget VALUES (1,'2026-12-01',10,80,true,'ops',NOW())");
            jdbc.update("""
                    INSERT INTO cost_alert (id,cost_day,budget_version,basis,alert_level,threshold_percent,
                        amount,triggered_at,acknowledged_by,acknowledged_at)
                    VALUES (UUID(),'2026-12-01',1,'ESTIMATED','WARNING',80,8,NOW(),'ops',NOW())
                    """);
            Flyway.configure().dataSource(source).target("10").load().migrate();
            Flyway.configure().dataSource(source).target("11").load().migrate();
            Flyway.configure().dataSource(source).target("12").load().migrate();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM message_outbox", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cost_budget WHERE app_id IS NULL", Integer.class))
                    .isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cost_alert WHERE resolved_at IS NULL "
                    + "AND acknowledged_by='ops' AND amount=8", Integer.class)).isOne();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cost_alert_source", Integer.class)).isZero();
            assertThat(jdbc.queryForList("SELECT * FROM model_price ORDER BY model_name")).isEqualTo(prices);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_bill", Integer.class)).isZero();
            assertThat(jdbc.queryForMap("SELECT * FROM quota_account")).isEqualTo(account);
            assertThat(jdbc.queryForMap("SELECT * FROM quota_ledger")).isEqualTo(ledger);
            assertThat(jdbc.queryForMap("SELECT * FROM daily_statement")).isEqualTo(statement);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM model_cost", Integer.class)).isZero();
        } finally {
            assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(database);
            jdbc.execute("DROP DATABASE " + database);
        }
    }
}
