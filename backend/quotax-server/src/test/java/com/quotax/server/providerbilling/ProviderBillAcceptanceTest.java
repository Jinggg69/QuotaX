package com.quotax.server.providerbilling;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quotax.common.ProviderBillConstants.AuditIssue;
import com.quotax.pojo.dto.ProviderBillBatchDTO;
import com.quotax.pojo.dto.ProviderBillDTO;
import com.quotax.pojo.dto.ProviderBillLineDTO;
import com.quotax.pojo.dto.ProviderBillReviewDTO;
import com.quotax.pojo.vo.ProviderBillIssueVO;
import com.quotax.pojo.vo.ProviderBillVO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named = "QUOTAX_TEST_DB_PASSWORD", matches = ".+")
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(properties = {
        "spring.datasource.username=quotax_test", "spring.datasource.password=${QUOTAX_TEST_DB_PASSWORD}",
        "quotax.operator.username=operator", "quotax.operator.password=test-only",
        "quotax.provider.type=mock", "quotax.rate-limit.enabled=false", "quotax.recovery.enabled=false",
        "quotax.billing.enabled=false", "quotax.reconciliation.enabled=false"
})
class ProviderBillAcceptanceTest {
    private static final String DATABASE = "quotax_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String BASE = "/admin/v1/provider-bills";
    private static final String BATCH = BASE + "/batch";
    private static final String RECHECK_BATCH = BATCH + "/recheck";
    private static final String DAY = BASE + "/2025-08-01";
    private static final String BODY = """
            {"provider":"deepseek","currency":"CNY","date":"2025-08-01","lines":[
             {"modelName":"deepseek-flash","billedCny":"0.000453","inputTokens":"129","outputTokens":"81"},
             {"modelName":"deepseek-v4-pro","billedCny":"1","inputTokens":"2","outputTokens":"3"}]}
            """;
    private static final String REVIEW = """
            {"modelName":"deepseek-v4-pro","version":1,"reason":"核实供应商账单"}
            """;

    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired ProviderBillService bills;
    private MockHttpSession session;
    private String csrfHeader;
    private String token;

    // 只连接本机随机测试库。
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        int port = Integer.parseInt(System.getenv().getOrDefault("QUOTAX_TEST_DB_PORT", "3306"));
        registry.add("spring.datasource.url", () -> "jdbc:mysql://127.0.0.1:" + port + "/" + DATABASE
                + "?createDatabaseIfNotExist=true&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true");
    }

    // 校验库名后清理测试数据。
    @AfterAll
    void cleanup() {
        assertThat(jdbc.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(DATABASE);
        jdbc.execute("DROP DATABASE " + DATABASE);
    }

    // 每次接口验收使用独立运营会话并在登录后刷新令牌。
    private void login() throws Exception {
        session = new MockHttpSession();
        csrf();
        mvc.perform(post("/admin/v1/session/login").session(session).header(csrfHeader, token)
                .param("username", "operator").param("password", "test-only")).andExpect(status().isNoContent());
        csrf();
    }

    // 获取当前会话的防伪令牌。
    private void csrf() throws Exception {
        var response = json.readTree(mvc.perform(get("/admin/v1/session/csrf").session(session))
                .andReturn().getResponse().getContentAsByteArray());
        csrfHeader = response.get("headerName").asText();
        token = response.get("token").asText();
    }

    // 使用运营会话提交账单操作。
    private ResultActions submit(String path, String body) throws Exception {
        return mvc.perform(post(path).session(session).header(csrfHeader, token)
                .contentType("application/json").content(body));
    }

    // 构造跨上海午夜、多状态和不同供应商的数据，确保只核对目标日期的真实调用。
    private void seed() {
        jdbc.update("INSERT INTO application (id, name) VALUES ('bill-app', '账单测试')");
        jdbc.update("""
                INSERT INTO gateway_call (request_id, app_id, idempotency_key, route_code, request_fingerprint,
                    pricing_version, pricing_mode, reserved_points, charged_points, input_tokens, output_tokens,
                    provider_request_id, status, reserve_ledger_id, created_at, updated_at, provider_type, model_name)
                SELECT id, 'bill-app', UUID(), 'summary', 'digest', 'v1','TOKEN',500,291,129,81,UUID(),
                       state_name,UUID(),ts,ts,provider,model FROM (
                    SELECT 'first' id,'SETTLED' state_name,'2025-08-01 15:59:59' ts,
                           'deepseek' provider,'deepseek-flash' model
                    UNION ALL SELECT 'next','SETTLED','2025-08-01 16:00:00','deepseek','deepseek-flash'
                    UNION ALL SELECT 'mock','SETTLED','2025-08-01 12:00:00','mock','deepseek-flash'
                    UNION ALL SELECT 'free','RELEASED','2025-08-01 12:00:00','deepseek','deepseek-flash'
                    UNION ALL SELECT 'pending','PENDING_REVIEW','2025-07-31 16:00:00','deepseek','other'
                ) AS samples
                """);
        jdbc.update("INSERT INTO model_cost (request_id, amount) SELECT request_id, 0.000453 FROM gateway_call WHERE app_id='bill-app'");
    }

    // 验证运营权限、双方缺失、差异复核、幂等和证据变化后的历史版本。
    @Test
    void importAndReview() throws Exception {
        seed();
        var account = jdbc.queryForMap("SELECT * FROM quota_account");
        mvc.perform(get(DAY)).andExpect(status().isUnauthorized());
        login();
        mvc.perform(post(BASE).session(session).contentType("application/json").content(BODY))
                .andExpect(status().isForbidden());
        mvc.perform(get(DAY).session(session)).andExpect(status().isNotFound());
        for (String invalid : List.of(BODY.replace("CNY", "USD"), BODY.replace("0.000453", "0.0000000000001"),
                BODY.replace("deepseek-flash", "deepseek-v4-pro"), BODY.replace("129", "-1"),
                BODY.replace("2025-08-01", "2099-01-01"))) {
            submit(BASE, invalid).andExpect(status().isBadRequest());
        }
        submit(BASE, BODY).andExpect(status().isOk())
                .andExpect(jsonPath("$.openCount").value(2))
                .andExpect(jsonPath("$.lines[0].confirmedCny").value("0.000453"))
                .andExpect(jsonPath("$.lines[1].differences[0]").value("MISSING_LOCAL"))
                .andExpect(jsonPath("$.lines[2].differences[0]").value("MISSING_PROVIDER"))
                .andExpect(jsonPath("$.lines[2].differences[1]").value("PENDING"))
                .andExpect(jsonPath("$.lines[2].estimatedCny").isEmpty());
        submit(BASE, BODY.replace("0.000453", "0.00045300")).andExpect(jsonPath("$.version").value(1));
        submit(BASE, BODY.replace("129", "100")).andExpect(status().isConflict());
        submit(DAY + "/review", REVIEW.replace("deepseek-v4-pro", "other")).andExpect(status().isConflict());
        submit(DAY + "/review", REVIEW).andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[1].reviewedBy").value("operator"))
                .andExpect(jsonPath("$.lines[1].confirmedCny").value("1"));
        submit(DAY + "/review", REVIEW).andExpect(status().isOk());
        submit(DAY + "/review", REVIEW.replace("核实", "更改")).andExpect(status().isConflict());
        submit(DAY + "/recheck", "").andExpect(jsonPath("$.version").value(1));
        String list = BASE + "?startDate=2025-08-01&endDate=2025-08-31";
        mvc.perform(get(list + "&openOnly=true").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].openCount").value(1));
        mvc.perform(get(list.replace("08-31", "12-31")).session(session)).andExpect(status().isBadRequest());
        jdbc.update("UPDATE gateway_call SET status='RELEASED' WHERE request_id='pending'");
        submit(DAY + "/recheck", "").andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.confirmedCny").value("1.000453"));
        mvc.perform(get(list + "&openOnly=true").session(session)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(list).session(session)).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].confirmedCny").value("1.000453"));
        submit(DAY + "/review", REVIEW).andExpect(status().isConflict());
        var corrected = BODY.replace("129", "100").replace("0.000453", "0.000454")
                .replace("\"lines\"", "\"replacesVersion\":2,\"lines\"");
        submit(BASE, corrected).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.lines[0].differences.length()").value(2))
                .andExpect(jsonPath("$.lines[0].deltaCny").value("0.000001"));
        mvc.perform(get(DAY + "?version=1").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(3))
                .andExpect(jsonPath("$.lines[1].reason").value("核实供应商账单"));
        jdbc.update("UPDATE model_cost SET amount=NULL WHERE request_id='first'");
        submit(DAY + "/review", REVIEW.replace("deepseek-v4-pro", "deepseek-flash").replace(":1", ":3"))
                .andExpect(status().isConflict());
        submit(DAY + "/recheck", "").andExpect(jsonPath("$.lines[0].differences[0]").value("INCOMPLETE"));
        assertThat(jdbc.queryForMap("SELECT * FROM quota_account")).isEqualTo(account);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quota_ledger", Integer.class)).isZero();
    }

    // 验证供应商空账单可揭示本地独有费用，补录后可自动匹配。
    @Test
    void missingProviderAndCorrection() {
        var date = LocalDate.of(2025, 5, 1);
        jdbc.update("INSERT INTO application (id, name) VALUES ('empty-bill', '空账单测试')");
        jdbc.update("""
                INSERT INTO gateway_call (request_id, app_id, idempotency_key, route_code, request_fingerprint,
                    pricing_version, pricing_mode, reserved_points, charged_points, input_tokens, output_tokens,
                    provider_request_id, status, reserve_ledger_id, created_at, updated_at, provider_type, model_name)
                VALUES ('empty-bill','empty-bill',UUID(),'summary','digest','v1','TOKEN',500,291,129,81,UUID(),
                       'SETTLED',UUID(),'2025-05-01 12:00:00',NOW(),'deepseek','deepseek-flash')
                """);
        jdbc.update("INSERT INTO model_cost (request_id, amount) VALUES ('empty-bill', 0.000453)");
        var missing = bills.upload("operator", new ProviderBillDTO("deepseek", "CNY", date, null, List.of()));
        assertThat(missing.billedCny()).isNull();
        assertThat(missing.openCount()).isOne();
        var corrected = bills.upload("operator", new ProviderBillDTO("deepseek", "CNY", date, 1,
                List.of(new ProviderBillLineDTO("deepseek-flash", "0.000453", "129", "81"))));
        assertThat(corrected.openCount()).isZero();
        assertThat(corrected.confirmedCny()).isEqualTo("0.000453");
    }

    // 验证整批回滚、按日期排序、幂等重试以及已有复核依据的保留。
    @Test
    void batchImportAndRollback() throws Exception {
        login();
        String first = BODY.replace("2025-08-01", "2025-04-01");
        String last = BODY.replace("2025-08-01", "2025-04-30");
        String batch = "{\"bills\":[" + last + "," + first + "]}";
        mvc.perform(post(BATCH).session(session).contentType("application/json").content(batch))
                .andExpect(status().isForbidden());
        submit(BASE, last).andExpect(status().isOk());
        submit(BASE + "/2025-04-30/review", REVIEW).andExpect(status().isOk());
        submit(BATCH, batch.replace("129", "130")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("2025-04-30")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_bill_day WHERE bill_day='2025-04-01'",
                Integer.class)).isZero();
        submit(BATCH, batch).andExpect(status().isOk())
                .andExpect(jsonPath("$.importedCount").value(1))
                .andExpect(jsonPath("$.unchangedCount").value(1))
                .andExpect(jsonPath("$.bills.length()").value(2))
                .andExpect(jsonPath("$.bills[0].date").value("2025-04-01"))
                .andExpect(jsonPath("$.bills[0].billedCny").value("1.000453"))
                .andExpect(jsonPath("$.bills[0].openCount").value(2))
                .andExpect(jsonPath("$.bills[1].openCount").value(1));
        submit(BATCH, batch.replace("0.000453", "0.00045300"))
                .andExpect(jsonPath("$.importedCount").value(0))
                .andExpect(jsonPath("$.unchangedCount").value(2));
        var saved = bills.get(LocalDate.of(2025, 4, 30), null);
        assertThat(saved.version()).isOne();
        assertThat(saved.lines().get(1).reviewedBy()).isEqualTo("operator");
        assertThat(bills.get(LocalDate.of(2025, 4, 1), null).operatorName()).isEqualTo("operator");
    }

    // 拦截更正、空账单、重复日期或模型、异常计量和跨期文件。
    @Test
    void rejectInvalidBatch() throws Exception {
        login();
        String day = BODY.replace("2025-08-01", "2025-01-01");
        var empty = new ProviderBillDTO("deepseek", "CNY", LocalDate.of(2025, 1, 1), null, List.of());
        for (String invalid : List.of("", "null", day + "," + day, json.writeValueAsString(empty),
                day.replace("\"lines\"", "\"replacesVersion\":1,\"lines\""),
                day.replace("deepseek-flash", "deepseek-v4-pro"), day.replace("129", "-1"),
                day.replace("CNY", "USD"), day.replace("2025-01-01", "2038-12-31"),
                day + "," + day.replace("2025-01-01", "2025-02-01"))) {
            submit(BATCH, "{\"bills\":[" + invalid + "]}").andExpect(status().isBadRequest());
        }
        assertThat(bills.list(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 2, 1), false)).isEmpty();
    }

    // 逆序上传相同账期时两批依次取得日锁，仅首次生成版本，且包含首尾两天。
    @Test
    void concurrentBatch() throws Exception {
        var lines = List.of(new ProviderBillLineDTO("deepseek-flash", "0.000000000001", "1", "1"));
        var first = new ProviderBillDTO("deepseek", "CNY", LocalDate.of(2025, 7, 1), null, lines);
        var last = new ProviderBillDTO("deepseek", "CNY", LocalDate.of(2025, 7, 31), null, lines);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> {
                start.await();
                return bills.uploadBatch("one", new ProviderBillBatchDTO(List.of(last, first)));
            });
            var b = pool.submit(() -> {
                start.await();
                return bills.uploadBatch("two", new ProviderBillBatchDTO(List.of(first, last)));
            });
            start.countDown();
            assertThat(List.of(a.get().importedCount(), b.get().importedCount())).containsExactlyInAnyOrder(2, 0);
            assertThat(a.get().bills()).isEqualTo(b.get().bills());
            assertThat(bills.get(first.date(), null).operatorName()).isEqualTo(bills.get(last.date(), null).operatorName());
        }
    }

    // 构造按 UTC 落库的调用，覆盖本地无供应商记录、待结算以及不计费的调用。
    private void auditCall(String id, String createdAt, String status, String provider, String model) {
        jdbc.update("INSERT INTO application (id, name) VALUES ('audit-app', '账期检查') ON DUPLICATE KEY UPDATE id=id");
        jdbc.update("""
                INSERT INTO gateway_call (request_id, app_id, idempotency_key, route_code, request_fingerprint,
                    pricing_version, pricing_mode, reserved_points, charged_points, input_tokens, output_tokens,
                    provider_request_id, status, reserve_ledger_id, created_at, updated_at, provider_type, model_name)
                VALUES (?, 'audit-app', UUID(), 'summary', 'digest', 'v1', 'TOKEN', 5, 1, 4, 2,
                    UUID(), ?, UUID(), ?, ?, ?, ?)
                """, id, status, createdAt, createdAt, provider, model);
        jdbc.update("INSERT INTO model_cost (request_id, amount) VALUES (?, 0.000000000001)", id);
    }

    // 独立检查历史账期，读取不能发布新版本，漏账、已变更和待复核互斥显示。
    @Test
    void auditClosedDays() throws Exception {
        String url = BASE + "/audit?startDate=2024-02-28&endDate=2024-03-03";
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        login();
        mvc.perform(get(url.replace("2024-03-03", "2024-05-28")).session(session))
                .andExpect(status().isBadRequest());
        mvc.perform(get(BASE + "/audit?startDate=2038-01-01&endDate=2038-01-01").session(session))
                .andExpect(status().isBadRequest());
        auditCall("audit-before", "2024-02-28 15:59:59", "SETTLED", "deepseek", "flash");
        auditCall("audit-next", "2024-02-28 16:00:00", "SETTLED", "deepseek", "flash");
        auditCall("audit-pending", "2024-03-01 00:00:00", "PENDING_REVIEW", "deepseek", "future");
        auditCall("audit-ignored", "2024-03-03 00:00:00", "RELEASED", "deepseek", "ignored");
        auditCall("audit-mock", "2024-03-03 00:00:01", "SETTLED", "mock", "ignored");
        var first = LocalDate.of(2024, 2, 28);
        var last = LocalDate.of(2024, 3, 3);
        var exact = List.of(new ProviderBillLineDTO("flash", "0.000000000001", "4", "2"));
        bills.upload("operator", new ProviderBillDTO("deepseek", "CNY", first.plusDays(1), null, exact));
        bills.upload("operator", new ProviderBillDTO("deepseek", "CNY", first.plusDays(2), null, List.of()));
        bills.upload("operator", new ProviderBillDTO("deepseek", "CNY", first.plusDays(3), null, exact));
        mvc.perform(get(url).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.usageDays").value(3))
                .andExpect(jsonPath("$.importedDays").value(3))
                .andExpect(jsonPath("$.issues.length()").value(3))
                .andExpect(jsonPath("$.issues[0].date").value("2024-03-02"))
                .andExpect(jsonPath("$.issues[0].issue").value("OPEN"))
                .andExpect(jsonPath("$.issues[1].pending").value(1))
                .andExpect(jsonPath("$.issues[2].date").value("2024-02-28"))
                .andExpect(jsonPath("$.issues[2].settled").value(1))
                .andExpect(jsonPath("$.issues[2].issue").value("MISSING"))
                .andExpect(jsonPath("$.issues[2].version").isEmpty())
                .andExpect(jsonPath("$.issues[2].models[0]").value("flash"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_bill_day WHERE bill_day=?",
                Integer.class, first)).isZero();
        bills.review("operator", first.plusDays(3), new ProviderBillReviewDTO(1, "flash", "核实其他系统费用"));
        jdbc.update("UPDATE gateway_call SET status='RELEASED' WHERE request_id='audit-pending'");
        jdbc.update("UPDATE gateway_call SET input_tokens=5 WHERE request_id='audit-next'");
        var result = bills.audit(first, last);
        assertThat(result.issues()).extracting(ProviderBillIssueVO::issue)
                .containsExactly(AuditIssue.CHANGED, AuditIssue.CHANGED, AuditIssue.MISSING);
        assertThat(result.issues().getFirst().models()).containsExactly("future");
        assertThat(bills.get(first.plusDays(1), null).version()).isOne();
        assertThat(bills.get(first.plusDays(1), null).confirmedCny()).isEqualTo("0.000000000001");
        bills.upload("operator", new ProviderBillDTO("deepseek", "CNY", first, null, exact));
        bills.recheck("operator", first.plusDays(2));
        bills.recheck("operator", first.plusDays(1));
        assertThat(bills.audit(first, last).issues()).singleElement().satisfies(issue -> {
            assertThat(issue.date()).isEqualTo(first.plusDays(1));
            assertThat(issue.issue()).isEqualTo(AuditIssue.OPEN);
            assertThat(issue.version()).isEqualTo(2);
        });
        bills.review("operator", first.plusDays(1), new ProviderBillReviewDTO(2, "flash", "已核调用明细"));
        assertThat(bills.audit(first, last).issues()).isEmpty();
        auditCall("audit-late", "2024-03-01 00:00:01", "SETTLED", "deepseek", "late");
        assertThat(bills.audit(first, last).issues()).singleElement().satisfies(issue -> {
            assertThat(issue.issue()).isEqualTo(AuditIssue.CHANGED);
            assertThat(issue.models()).containsExactly("late");
        });
    }

    // 在上海历史夏令时结束前后分别归日，同一查询的首尾均包含在 90 天限制内。
    @Test
    void auditHistoricalTimeChange() {
        var start = LocalDate.of(1990, 7, 15);
        var end = start.plusDays(89);
        auditCall("audit-summer", "1990-07-15 15:30:00", "SETTLED", "deepseek", "summer");
        auditCall("audit-autumn", "1990-10-01 15:30:00", "SETTLED", "deepseek", "autumn");
        var audit = bills.audit(start, end);
        assertThat(audit.issues()).extracting(ProviderBillIssueVO::date)
                .containsExactly(LocalDate.of(1990, 10, 1), LocalDate.of(1990, 7, 16));
        assertThat(bills.audit(start, start).usageDays()).isZero();
        assertThat(bills.audit(start.plusDays(1), start.plusDays(1)).usageDays()).isOne();
    }

    // 验证批量重核的版本保护、原子性、操作人和复核记录，保留未选择日期的快照。
    @Test
    void recheckSelectedDates() throws Exception {
        login();
        var first = LocalDate.of(2024, 10, 10);
        var middle = first.plusDays(1);
        var last = first.plusDays(2);
        var line = new ProviderBillLineDTO("flash", "0.000000000001", "4", "2");
        var other = new ProviderBillLineDTO("pro", "1", "4", "2");
        for (var day : List.of(first, middle, last)) {
            bills.upload("importer", new ProviderBillDTO("deepseek", "CNY", day, null, List.of(line, other)));
            bills.review("reviewer", day, new ProviderBillReviewDTO(1, "pro", "核对额外费用"));
            auditCall("late-" + day, day + " 10:00:00", "SETTLED", "deepseek", "flash");
        }
        String batch = """
                {"bills":[{"date":"2024-10-12","version":1},{"date":"2024-10-10","version":1}]}
                """;
        mvc.perform(post(RECHECK_BATCH).session(session).contentType("application/json").content(batch))
                .andExpect(status().isForbidden());
        submit(RECHECK_BATCH, batch.replace("10-12", "10-10")).andExpect(status().isBadRequest());
        submit(RECHECK_BATCH, batch.replace("10-12", "01-12")).andExpect(status().isBadRequest());
        submit(RECHECK_BATCH, batch.replace(":1", ":0")).andExpect(status().isBadRequest());
        submit(RECHECK_BATCH, "{\"bills\":[]}").andExpect(status().isBadRequest());
        submit(RECHECK_BATCH, batch.replace("10-12", "10-13")).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM provider_bill_day WHERE bill_day='2024-10-13'",
                Integer.class)).isZero();
        bills.recheck("another", last);
        submit(RECHECK_BATCH, batch).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("2024-10-12")));
        assertThat(bills.get(first, null).version()).isOne();
        String refreshed = batch.replaceFirst(":1", ":2");
        submit(RECHECK_BATCH, refreshed).andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(1))
                .andExpect(jsonPath("$.unchangedCount").value(1))
                .andExpect(jsonPath("$.bills[0].date").value("2024-10-10"))
                .andExpect(jsonPath("$.bills[0].confirmedCny").value("1.000000000001"))
                .andExpect(jsonPath("$.bills[0].version").value(2))
                .andExpect(jsonPath("$.bills[1].version").value(2));
        var saved = bills.get(first, null);
        assertThat(saved.operatorName()).isEqualTo("operator");
        assertThat(saved.operation()).isEqualTo("RECHECK");
        assertThat(saved.lines().get(1).reviewedBy()).isEqualTo("reviewer");
        assertThat(bills.get(first, 1).openCount()).isOne();
        assertThat(bills.get(middle, null).version()).isOne();
        assertThat(bills.get(last, null).operatorName()).isEqualTo("another");
        submit(RECHECK_BATCH, batch.replace(":1", ":2")).andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(0)).andExpect(jsonPath("$.unchangedCount").value(2));
        assertThat(bills.get(first, null)).isEqualTo(saved);
        assertThat(bills.audit(first, last).issues()).extracting(ProviderBillIssueVO::date).containsExactly(middle);
    }

    // 两个导入事务争用同一天时只生成一份账单。
    @Test
    void concurrentUpload() throws Exception {
        var date = LocalDate.of(2025, 3, 10);
        var request = new ProviderBillDTO("deepseek", "CNY", date, null,
                List.of(new ProviderBillLineDTO("deepseek-flash", "1", "1", "1")));
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<ProviderBillVO> task = () -> {
                start.await();
                return bills.upload("operator", request);
            };
            var first = pool.submit(task);
            var second = pool.submit(task);
            start.countDown();
            assertThat(first.get()).isEqualTo(second.get());
            assertThat(bills.get(date, null).version()).isOne();
        }
    }
}
