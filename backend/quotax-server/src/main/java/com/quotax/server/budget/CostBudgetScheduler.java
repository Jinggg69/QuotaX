package com.quotax.server.budget;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "quotax.cost-budget.scan-enabled", havingValue = "true", matchIfMissing = true)
class CostBudgetScheduler {
    private static final Logger log = LoggerFactory.getLogger(CostBudgetScheduler.class);
    private final CostBudgetService budgets;

    // 定时器通过独立服务开启检查事务。
    CostBudgetScheduler(CostBudgetService budgets) {
        this.budgets = budgets;
    }

    // 扫描失败由下一轮重新检查，不影响模型请求和额度结算。
    @Scheduled(fixedDelayString = "${quotax.cost-budget.fixed-delay-ms:60000}")
    void scan() {
        try {
            budgets.scan();
        } catch (RuntimeException e) {
            log.warn("Cost budget scan failed error={}", e.getClass().getSimpleName());
        }
    }
}
