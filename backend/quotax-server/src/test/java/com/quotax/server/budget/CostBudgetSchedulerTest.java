package com.quotax.server.budget;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class CostBudgetSchedulerTest {
    private final CostBudgetService budgets = mock(CostBudgetService.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withBean(CostBudgetService.class, () -> budgets)
            .withUserConfiguration(ScanConfiguration.class)
            .withPropertyValues("quotax.cost-budget.fixed-delay-ms=50");

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @Import(CostBudgetScheduler.class)
    static class ScanConfiguration {}

    // 实际启动 Spring 定时器，确认未指定开关时会按配置间隔重复检查。
    @Test
    void scansByDefault() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(CostBudgetScheduler.class);
            verify(budgets, timeout(5000).atLeast(2)).scan();
        });
    }

    // 关闭后台扫描时不创建调度器，其他业务仍可使用预算服务。
    @Test
    void disabledScanKeepsBudgetService() {
        runner.withPropertyValues("quotax.cost-budget.scan-enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean(CostBudgetScheduler.class).hasSingleBean(CostBudgetService.class);
            verifyNoInteractions(budgets);
        });
    }
}
