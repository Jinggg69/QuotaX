package com.quotax.server;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.ActionDTO;
import com.quotax.pojo.dto.CallingApplicationDTO;
import com.quotax.pojo.dto.DemoCallDTO.Scenario;
import com.quotax.pojo.dto.GrantDTO;
import com.quotax.pojo.dto.ParametersDTO;
import com.quotax.pojo.vo.BalanceVO;
import com.quotax.pojo.vo.BillLineVO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.pojo.vo.LedgerEntryVO;
import com.quotax.pojo.vo.SpendingVO;
import com.quotax.server.billing.BillingService;
import com.quotax.server.gateway.CallService;
import com.quotax.server.provider.MockProviderGateway;
import com.quotax.server.quota.QuotaService;
import com.quotax.server.reconciliation.ReconciliationService;
import com.quotax.server.recovery.RecoveryService;
import com.quotax.server.web.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static com.quotax.common.GatewayConstants.ROUTE_CLASSIFY;
import static com.quotax.common.GatewayConstants.ROUTE_SUMMARY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_DB_PASSWORD", matches = ".+")
@SpringBootTest(properties = {
        "quotax.provider.type=mock",
        "spring.datasource.username=quotax_test",
        "spring.datasource.password=${QUOTAX_TEST_DB_PASSWORD}",
        "quotax.operator.password=acceptance-test-only",
        "quotax.cost-budget.scan-enabled=false",
        "quotax.recovery.enabled=false", "quotax.recovery.interval-seconds=30",
        "quotax.billing.enabled=false", "quotax.reconciliation.enabled=false"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class QuotaAcceptanceTest {
    private static final String DATABASE = "quotax_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final CallingApplicationDTO APP = new CallingApplicationDTO(UUID.randomUUID().toString());
    private static final ParametersDTO SUMMARY = new ParametersDTO("0123456789", 10);
    private static final Instant START = Instant.parse("2026-01-01T15:59:00Z");

    @Autowired JdbcTemplate jdbc;
    @Autowired QuotaService quota;
    @Autowired CallService calls;
    @Autowired MockProviderGateway provider;
    @Autowired RecoveryService recovery;
    @Autowired BillingService billing;
    @Autowired ReconciliationService reconciliation;
    @MockitoBean Clock clock;

    // 仅连接本机随机命名的专用测试库，每个用例从 Flyway 空库迁移开始。
    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        int port = Integer.parseInt(System.getenv().getOrDefault("QUOTAX_TEST_DB_PORT", "3306"));
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + port + "/" + DATABASE
                + "?createDatabaseIfNotExist=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
    }

    // 在上海时间 23:59 建立应用和 100 点共享账户，关闭自动调度以便逐步核验。
    @BeforeEach
    void prepareAccount() {
        when(clock.getZone()).thenReturn(QuotaConstants.BOOKING_ZONE);
        when(clock.instant()).thenReturn(START);
        jdbc.update("INSERT INTO application (id, name) VALUES (?, ?)", APP.id(), "验收应用");
        quota.grant("operator", new GrantDTO("grant", "100", "验收初始额度"));
    }

    // 仅移除本次测试生成的随机库，防止误操作开发库。
    @AfterEach
    void removeTestDatabase() {
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(DATABASE);
        jdbc.execute("DROP DATABASE " + DATABASE);
    }

    // AC-03 两笔试算均通过后同时预占，验证事务内重新检查余额且只有一笔成功。
    @Test
    void concurrentReservationsCannotOverdraw() throws Exception {
        var input = new ParametersDTO("0123456789", 35);
        assertThat(calls.estimate(ROUTE_SUMMARY, input).reservedPoints()).isEqualTo("80");
        assertThat(calls.estimate(ROUTE_SUMMARY, input).shortfallPoints()).isEqualTo("0");
        assertThat(quota.balance()).isEqualTo(new BalanceVO("100", "0", "1"));
        assertThat(provider.invocationCount()).isZero();
        var results = race(() -> {
            try {
                var call = calls.submit(APP, ROUTE_SUMMARY, UUID.randomUUID().toString(),
                        input, Scenario.TIMEOUT_RECOVERY);
                return call.status().name();
            } catch (ApiException exception) {
                return exception.code();
            }
        });
        assertThat(results).containsExactlyInAnyOrder("PENDING_REVIEW", ApiErrorCodes.INSUFFICIENT_QUOTA);
        assertThat(quota.balance()).isEqualTo(new BalanceVO("20", "80", "2"));
        assertThat(provider.invocationCount()).isOne();
        assertThat(quota.ledger(APP.id(), null)).extracting(LedgerEntryVO::action).containsExactly("RESERVE");
    }

    // AC-02 同键并发请求只派发一次，重试复用原请求号和结算流水。
    @Test
    void concurrentRetriesDispatchOnce() throws Exception {
        var responses = race(() -> calls.submit(APP, ROUTE_SUMMARY, "retry", SUMMARY));
        var settled = calls.submit(APP, ROUTE_SUMMARY, "retry", SUMMARY);
        assertThat(responses).extracting(CallVO::requestId).containsOnly(settled.requestId());
        assertThat(provider.invocationCount()).isOne();
        assertSingleSettlement(settled);
    }

    // AC-05 明确失败后重放免扣费回执并重复恢复，仅释放一次且不进入账单。
    @Test
    void freeFailureReleasesOnlyOnce() {
        var released = calls.submit(APP, ROUTE_SUMMARY, "free", SUMMARY, Scenario.FREE_FAILURE);
        var call = calls.findCallByRequestId(released.requestId());
        assertThat(released.status()).isEqualTo(CallVO.Status.RELEASED);
        assertThat(calls.applyReceipt(call.requestId(), provider.findResult(call.providerRequestId()).orElseThrow()))
                .isEqualTo(released);
        recovery.recoverDueRequests();
        recovery.recoverDueRequests();
        assertThat(quota.balance()).isEqualTo(new BalanceVO("100", "0", "3"));
        assertThat(quota.ledger(APP.id(), null)).extracting(LedgerEntryVO::action)
                .containsExactlyInAnyOrder("RESERVE", "RELEASE");
        assertThat(billing.preview().chargedPoints()).isEqualTo("0");
        assertThat(billing.lines(billing.preview().bookDay())).isEmpty();
    }

    // AC-06 两个恢复执行者同时处理同一成功回执，最后只扣一次额度。
    @Test
    void concurrentReceiptsSettleOnlyOnce() throws Exception {
        var pending = calls.submit(APP, ROUTE_SUMMARY, "timeout", SUMMARY, Scenario.TIMEOUT_RECOVERY);
        assertThat(pending.status()).isEqualTo(CallVO.Status.PENDING_REVIEW);
        assertThat(quota.balance()).isEqualTo(new BalanceVO("70", "30", "2"));
        var call = calls.findCallByRequestId(pending.requestId());
        var result = provider.findResult(call.providerRequestId()).orElseThrow();
        var responses = race(() -> calls.applyReceipt(call.requestId(), result));
        assertThat(responses.getFirst()).isEqualTo(responses.getLast());
        assertSingleSettlement(responses.getFirst());
    }

    // AC-11 核验恢复期限及跨午夜结算，账单按结算日归集并保留前一天的调用时间。
    @Test
    void recoveryBooksOnSettlementDay() {
        var pending = calls.submit(APP, ROUTE_SUMMARY, "midnight", SUMMARY, Scenario.TIMEOUT_RECOVERY);
        recovery.recoverDueRequests();
        assertThat(quota.balance()).isEqualTo(new BalanceVO("70", "30", "2"));
        when(clock.instant()).thenReturn(START.plusSeconds(120));
        recovery.recoverDueRequests();
        recovery.recoverDueRequests();
        assertSingleSettlement(calls.find(APP, pending.requestId()));
        LocalDate day = LocalDate.of(2026, 1, 2);
        assertThat(billing.generate(day.minusDays(1)).chargedPoints()).isEqualTo("0");
        assertThat(billing.preview().chargedPoints()).isEqualTo("18");
        assertThat(billing.lines(day)).extracting(BillLineVO::calledAt).containsExactly(START);
    }

    // 验证工作台分开统计发起日与入账日，排除释放流水并限制近期明细条数。
    @Test
    void overviewSeparatesCallsAndCharges() {
        calls.submit(APP, ROUTE_SUMMARY, "pending", SUMMARY, Scenario.TIMEOUT_RECOVERY);
        assertThat(billing.overview().pending()).isOne();
        when(clock.instant()).thenReturn(START.plusSeconds(120));
        var overnight = billing.overview();
        assertThat(overnight.callsToday()).isZero();
        assertThat(overnight.pending()).isOne();
        assertThat(overnight.spending()).isEmpty();

        recovery.recoverDueRequests();
        calls.submit(APP, ROUTE_SUMMARY, "free", SUMMARY, Scenario.FREE_FAILURE);
        for (int index = 0; index < 5; index++) {
            calls.submit(APP, ROUTE_CLASSIFY, "classify-" + index, new ParametersDTO("工单", null));
        }
        var overview = billing.overview();
        assertThat(overview.today()).isEqualTo(LocalDate.of(2026, 1, 2));
        assertThat(overview.callsToday()).isEqualTo(6);
        assertThat(overview.pending()).isZero();
        assertThat(overview.recent()).hasSize(5);
        assertThat(overview.spending()).containsExactly(new SpendingVO(overview.today(), APP.id(), "43"));
        when(clock.instant()).thenReturn(START.plusSeconds(120).plusSeconds(30 * 86400L));
        assertThat(billing.overview().spending()).isEmpty();
    }

    // AC-08、AC-09 核验重复出账、差异去重、草稿阻断及重建后发布。
    @Test
    void mismatchedDraftStaysBlockedUntilRebuilt() {
        var summary = calls.submit(APP, ROUTE_SUMMARY, "summary", SUMMARY);
        var classify = calls.submit(APP, ROUTE_CLASSIFY, "classify", new ParametersDTO("工单", null));
        LocalDate day = billing.preview().bookDay();
        when(clock.instant()).thenReturn(START.plusSeconds(120));
        var draft = billing.generate(day);
        assertThat(billing.generate(day)).isEqualTo(draft);
        assertThat(draft.chargedPoints()).isEqualTo("23");
        assertThat(billing.lines(day)).extracting(BillLineVO::callLedgerId)
                .containsExactlyInAnyOrder(summary.settlementLedgerId(), classify.settlementLedgerId());

        jdbc.update("UPDATE daily_statement SET charged_points = 22 WHERE book_day = ?", day);
        var first = reconciliation.scan(day);
        assertThat(first).hasSize(1);
        assertThat(reconciliation.scan(day)).isEqualTo(first);
        var diff = first.getFirst();
        assertThat(diff.rule()).isEqualTo("STATEMENT_LEDGER_MISMATCH");
        assertThat(diff.status()).isEqualTo("OPEN");
        assertThat(diff.expected()).isEqualTo("23");
        assertThat(diff.actual()).isEqualTo("22");
        assertThat(diff.evidenceIds()).contains(day.toString());
        assertThat(billing.generate(day).status()).isEqualTo("DRAFT");

        var rebuild = new ActionDTO(ActionDTO.ActionType.REBUILD_DRAFT, "rebuild", "按流水重建");
        assertThat(reconciliation.act("operator", diff.id(), rebuild).status()).isEqualTo("RESOLVED");
        assertThat(billing.generate(day).status()).isEqualTo("PUBLISHED");
        assertThat(billing.generate(day).chargedPoints()).isEqualTo("23");
    }

    // AC-12 超额回执在人工审批前保持冻结，重复审批只产生一笔扣费和一条审核记录。
    @Test
    void capApprovalPreservesOriginalChargeAndDifference() {
        var pending = calls.submit(APP, ROUTE_SUMMARY, "cap", SUMMARY, Scenario.OVER_CAP);
        assertThat(pending.status()).isEqualTo(CallVO.Status.PENDING_REVIEW);
        assertThat(quota.balance()).isEqualTo(new BalanceVO("70", "30", "2"));
        var diffs = reconciliation.scan(null).stream()
                .filter(diff -> diff.rule().equals("OVER_CAP_CHARGE")).toList();
        assertThat(diffs).hasSize(1);
        var diff = diffs.getFirst();
        assertThat(diff.evidenceIds()).contains(pending.requestId());
        var action = new ActionDTO(ActionDTO.ActionType.APPROVE_CAP, "approve", "按预占上限结算");
        var resolved = reconciliation.act("operator", diff.id(), action);
        assertThat(resolved.status()).isEqualTo("RESOLVED");
        assertThat(reconciliation.act("operator", diff.id(), action)).isEqualTo(resolved);
        var settled = calls.find(APP, pending.requestId());
        assertThat(settled.status()).isEqualTo(CallVO.Status.SETTLED);
        assertThat(settled.chargedPoints()).isEqualTo("30");
        assertThat(quota.balance()).isEqualTo(new BalanceVO("70", "0", "3"));
        var audit = jdbc.queryForMap("""
                SELECT original_calculated_points, approved_charged_points, cap_diff_points, settlement_ledger_id
                FROM reconciliation_action WHERE diff_id = ?
                """, diff.id());
        assertThat(audit).containsEntry("original_calculated_points", 35L)
                .containsEntry("approved_charged_points", 30L)
                .containsEntry("cap_diff_points", 5L)
                .containsEntry("settlement_ledger_id", settled.settlementLedgerId());
    }

    // 核对摘要请求的终态、余额版本及唯一的预占和结算流水。
    private void assertSingleSettlement(CallVO settled) {
        assertThat(settled.status()).isEqualTo(CallVO.Status.SETTLED);
        assertThat(settled.chargedPoints()).isEqualTo("18");
        assertThat(quota.balance()).isEqualTo(new BalanceVO("82", "0", "3"));
        var ledger = quota.ledger(APP.id(), null);
        assertThat(ledger).extracting(LedgerEntryVO::action).containsExactlyInAnyOrder("RESERVE", "SETTLE");
        assertThat(ledger).filteredOn(entry -> entry.action().equals("SETTLE"))
                .extracting(LedgerEntryVO::id).containsExactly(settled.settlementLedgerId());
    }

    // 让两个独立线程同时开始业务操作，限时等待并传递任一线程抛出的异常。
    private static <T> List<T> race(Callable<T> operation) throws Exception {
        var start = new CyclicBarrier(2);
        Callable<T> worker = () -> {
            start.await(5, TimeUnit.SECONDS);
            return operation.call();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(worker);
            var second = pool.submit(worker);
            return List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS));
        }
    }
}
