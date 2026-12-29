package com.quotax.server.budget;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.quotax.common.CostBudgetConstants.Basis;
import com.quotax.common.CostBudgetConstants.Level;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.CostBudgetDTO;
import com.quotax.pojo.vo.CostAlertVO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_DB_PASSWORD", matches = ".+")
@SpringBootTest(properties = {
        "spring.datasource.username=quotax_test", "spring.datasource.password=${QUOTAX_TEST_DB_PASSWORD}",
        "quotax.operator.username=operator", "quotax.operator.password=test-only", "quotax.provider.type=mock",
        "quotax.rate-limit.enabled=false", "quotax.recovery.enabled=false", "quotax.cost-budget.scan-enabled=false",
        "quotax.billing.enabled=false", "quotax.reconciliation.enabled=false", "quotax.messages.enabled=true",
        "quotax.messages.webhook-url=http://127.0.0.1:1", "quotax.messages.webhook-token=", "quotax.messages.transport=local"
})
@Transactional
@DirtiesContext
class ApplicationBudgetTest {
    private static final String DB = "quotax_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 26);
    @Autowired JdbcTemplate jdbc;
    @Autowired CostBudgetService budgets;
    @Autowired CostAlertService alerts;
    @Autowired BudgetExecutionService execution;
    @TestBean(enforceOverride = true) Clock billingClock;

    // 固定上海当前日期，避免跨午夜导致测试漂移。
    static Clock billingClock() {
        return Clock.fixed(Instant.parse("2026-12-26T01:00:00Z"), QuotaConstants.BOOKING_ZONE);
    }

    // 每次测试运行使用独立的本机临时数据库。
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        int port = Integer.parseInt(System.getenv().getOrDefault("QUOTAX_TEST_DB_PORT", "3306"));
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + port + "/" + DB
                + "?createDatabaseIfNotExist=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
    }

    // 安全核对临时数据库名后清理本组测试数据。
    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(DB);
        jdbc.execute("DROP DATABASE " + DB);
    }

    // 准备两个独立应用和上海午夜两侧的调用。
    @BeforeEach
    void seed() {
        jdbc.update("INSERT INTO application (id,name) VALUES ('a','日报'), ('b','客服')");
        jdbc.update("""
                INSERT INTO gateway_call (request_id, app_id, idempotency_key, route_code, request_fingerprint,
                    pricing_version, pricing_mode, reserved_points, charged_points, provider_request_id,
                    status, reserve_ledger_id, created_at, updated_at, provider_type, model_name)
                SELECT id, app, UUID(), 'summary', 'digest', 'v1', 'TOKEN', 1, 1, UUID(), 'SETTLED', UUID(),
                    ts, ts, 'deepseek', model FROM (
                    SELECT 'a1' id, 'a' app, 'deepseek-flash' model, '2026-12-25 16:00:00' ts
                    UNION ALL SELECT 'a2', 'a', 'deepseek-flash', '2026-12-25 15:59:59'
                    UNION ALL SELECT 'b1', 'b', 'deepseek-pro', '2026-12-25 16:00:00'
                ) calls
                """);
        jdbc.update("INSERT INTO model_cost (request_id, amount) VALUES ('a1',8), ('a2',9), ('b1',16)");
    }

    // 共享与应用预算越线时分别留存证据，重复扫描只为每条新预警入队一次。
    @Test
    void independentThresholdsAndSources() {
        jdbc.update("""
                INSERT INTO cost_budget VALUES
                (1,'2026-12-25', 25,80,true,'ops',NOW(),NULL),
                (2,'2026-12-25', 10,80,true,'ops',NOW(),'a'),
                (3,'2026-12-26', 15,80,true,'ops',NOW(),'b')
                """);
        budgets.scan();
        budgets.scan();
        var all = alerts.alerts(false, false, 1, null);
        assertThat(all.records()).hasSize(4);
        assertThat(jdbc.queryForList("""
                SELECT id FROM message_outbox WHERE event_type='COST_ALERT' AND status='PENDING'
                    AND attempts=0 AND due_at IS NOT NULL
                """, String.class)).containsExactlyInAnyOrderElementsOf(all.records().stream().map(CostAlertVO::id).toList());
        assertThat(all.records()).filteredOn(row -> row.appId() == null).singleElement()
                .satisfies(row -> assertThat(alerts.detail(row.id()).models()).hasSize(2));
        var daily = alerts.alerts(false, false, 1, "a");
        assertThat(daily.unread()).isEqualTo(2);
        assertThat(daily.globalUnread()).isEqualTo(4);
        assertThat(daily.records()).extracting(CostAlertVO::date).containsExactlyInAnyOrder(DAY, DAY.minusDays(1));
        for (var row : daily.records()) {
            assertThat(row.level()).isEqualTo(Level.WARNING);
            var detail = alerts.detail(row.id());
            assertThat(detail.applications()).hasSize(1);
            assertThat(detail.applications().getFirst().key()).isEqualTo("a");
            assertThat(detail.models()).hasSize(1);
            assertThat(detail.models().getFirst().key()).isEqualTo("deepseek-flash");
        }
        assertThat(alerts.alerts(false, false, 1, "b").records().getFirst().level()).isEqualTo(Level.LIMIT);
        assertThat(budgets.report(DAY, null).estimated().amountCny()).isEqualTo("24");
        assertThat(budgets.report(DAY, "a").estimated().amountCny()).isEqualTo("8");
    }

    // 保存、手动补查和扫描复用同一事件，事务回滚后不能留下孤立消息。
    @Test
    void rollbackRemovesAlertAndMessage() {
        budgets.save("ops", new CostBudgetDTO(0, "10", 80, true), "a");
        budgets.check(DAY, "a");
        budgets.scan();
        assertThat(alerts.unread()).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM message_outbox", Integer.class)).isOne();
        TestTransaction.flagForRollback();
        TestTransaction.end();
        assertThat(alerts.unread()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM message_outbox", Integer.class)).isZero();
    }

    // 共享预算和其他应用暂停时，单应用仍能触发，供应商确认金额不会进入应用。
    @Test
    void independentlyPausedAndConfirmed() {
        jdbc.update("""
                INSERT INTO cost_budget VALUES
                (1,'2026-12-25', 1,80,false,'ops',NOW(),NULL),
                (2,'2026-12-25', 10,80,true,'ops',NOW(),'a'),
                (3,'2026-12-25', 1,80,true,'ops',NOW(),'b'),
                (4,'2026-12-26', 1,80,false,'ops',NOW(),'b')
                """);
        jdbc.update("INSERT INTO provider_bill_day VALUES ('2026-12-25',1)");
        jdbc.update("INSERT INTO provider_bill VALUES ('2026-12-25',1,'IMPORT','ops',NOW())");
        jdbc.update("""
                INSERT INTO provider_bill_line VALUES ('2026-12-25',1,'deepseek-flash',
                    60,1,1,1,0,0,60,1,1,NULL,NULL,NULL)
                """);
        budgets.scan();
        var prior = budgets.check(DAY.minusDays(1), "a");
        assertThat(prior.confirmed().amountCny()).isNull();
        assertThat(prior.billVersion()).isNull();
        assertThat(budgets.report(DAY.minusDays(1), null).confirmed().amountCny()).startsWith("60");
        assertThat(alerts.alerts(false, false, 1, null).records())
                .hasSize(2).allMatch(row -> "a".equals(row.appId()) && row.basis() == Basis.ESTIMATED);
        budgets.save("ops", new CostBudgetDTO(4, "1", 80, true), "b");
        assertThat(alerts.alerts(false, false, 1, "b").unread()).isOne();
        assertThat(budgets.history(null, "b").records()).hasSize(3);
        assertThat(budgets.history(null, "a").records()).hasSize(1);
        assertThat(budgets.report(null, null).monitoringEnabled()).isFalse();
    }

    // 未设置共享预算时应用监控独立工作，首次设置前的调用日不会追溯触发。
    @Test
    void noSharedBudget() {
        jdbc.update("INSERT INTO cost_budget VALUES (1,'2026-12-26',10,80,true,'ops',NOW(),'a')");
        budgets.scan();
        assertThat(alerts.alerts(false, false, 1, null).records()).singleElement()
                .satisfies(row -> assertThat(row.date()).isEqualTo(DAY));
        assertThat(budgets.report(null, null).budget()).isNull();
        assertThat(budgets.report(null, "b").budget()).isNull();
        assertThat(budgets.check(DAY.minusDays(1), "a").budget()).isNull();
        assertThat(alerts.unread()).isOne();
    }

    // 区间报表采用当天最终版本，费用缺失及暂停不参与对比，其他日的节余不能抵消超支。
    @Test
    void executionUsesDailyBudgets() {
        jdbc.update("""
                INSERT INTO cost_budget VALUES
                (1,'2026-12-22', 12,80,true,'ops',NOW(),NULL),
                (2,'2026-12-24', 12,80,false,'ops',NOW(),NULL),
                (3,'2026-12-25', 5,80,true,'ops',NOW(),NULL),
                (4,'2026-12-25', 8,80,true,'ops',NOW(),NULL),
                (5,'2026-12-26', 40,80,true,'ops',NOW(),NULL),
                (6,'2026-12-20', 10,80,true,'ops',NOW(),'a')
                """);
        var report = execution.report(DAY.minusDays(3), DAY, null);
        assertThat(report.days()).hasSize(4);
        assertThat(report.enabledDays()).isEqualTo(3);
        assertThat(report.plannedCny()).isEqualTo("60");
        assertThat(report.days().get(1).budget().version()).isEqualTo(4);
        assertThat(report.days().get(2).budget().enabled()).isFalse();
        assertThat(report.days().getLast().budget().version()).isOne();
        assertThat(report.estimated().comparedDays()).isEqualTo(2);
        assertThat(report.estimated().amountCny()).isEqualTo("33");
        assertThat(report.estimated().budgetCny()).isEqualTo("48");
        assertThat(report.estimated().usedPercent()).isEqualTo("68.75");
        assertThat(report.estimated().overBudgetDays()).isOne();
        assertThat(report.estimated().overBudgetCny()).isEqualTo("1");
        assertThat(report.confirmed().comparedDays()).isZero();
        assertThat(report.confirmed().amountCny()).isNull();
        var app = execution.report(DAY.minusDays(1), DAY, "a");
        assertThat(app.estimated().usedPercent()).isEqualTo("85.00");
        assertThat(app.estimated().overBudgetCny()).isEqualTo("0");
        assertThat(app.confirmed()).isNull();
        var unconfigured = execution.report(DAY, DAY, "b");
        assertThat(unconfigured.days().getFirst().estimated().amountCny()).isEqualTo("16");
        assertThat(unconfigured.plannedCny()).isNull();
        assertThat(unconfigured.estimated().usedPercent()).isNull();
        assertThat(alerts.unread()).isZero();
    }
}
