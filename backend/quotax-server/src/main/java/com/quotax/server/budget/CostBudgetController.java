package com.quotax.server.budget;

import java.security.Principal;
import java.time.LocalDate;
import java.util.UUID;

import com.quotax.common.ApiPaths;
import com.quotax.common.CostBudgetConstants;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.CostBudgetDTO;
import com.quotax.pojo.dto.ResolveCostAlertDTO;
import com.quotax.pojo.vo.BudgetReportVO;
import com.quotax.pojo.vo.CostAlertDetailVO;
import com.quotax.pojo.vo.CostAlertPageVO;
import com.quotax.pojo.vo.CostBudgetHistoryVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1 + CostBudgetConstants.PATH)
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class CostBudgetController {
    private final CostBudgetService budgets;
    private final CostAlertService alerts;

    // 注入运营成本预算和预警处置服务。
    CostBudgetController(CostBudgetService budgets, CostAlertService alerts) {
        this.budgets = budgets;
        this.alerts = alerts;
    }

    // 只读查看指定日期的预算使用情况，默认上海今天。
    @GetMapping
    BudgetReportVO report(@RequestParam(required = false) LocalDate date) {
        return budgets.report(date);
    }

    // 从最新或指定的预警关联版本向前查询预算变更。
    @GetMapping(CostBudgetConstants.HISTORY)
    CostBudgetHistoryVO history(@RequestParam(required = false) Integer throughVersion) {
        return budgets.history(throughVersion);
    }

    // 修改日预算并立即检查今天的费用。
    @PostMapping
    BudgetReportVO save(Principal operator, @Valid @RequestBody CostBudgetDTO request) {
        return budgets.save(operator.getName(), request);
    }

    // 手动检查指定日期，支持补查较早的供应商账单。
    @PostMapping(CostBudgetConstants.CHECK)
    BudgetReportVO check(@RequestParam(required = false) LocalDate date) {
        return budgets.check(date);
    }

    // 按阅读及处理状态分页查看站内预警。
    @GetMapping(CostBudgetConstants.ALERTS)
    CostAlertPageVO alerts(@RequestParam(defaultValue = "false") boolean unreadOnly,
                           @RequestParam(defaultValue = "false") boolean unresolvedOnly,
                           @RequestParam(defaultValue = "1") int page) {
        return alerts.alerts(unreadOnly, unresolvedOnly, page);
    }

    // 为导航栏提供轻量的未读计数。
    @GetMapping(CostBudgetConstants.COUNT)
    long unread() {
        return alerts.unread();
    }

    // 将指定预警标记为已读。
    @PostMapping(CostBudgetConstants.ACK)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void acknowledge(Principal operator, @PathVariable UUID id) {
        alerts.acknowledge(id.toString(), operator.getName());
    }

    // 查询预警触发时的费用来源和处置记录。
    @GetMapping(CostBudgetConstants.DETAIL)
    CostAlertDetailVO detail(@PathVariable UUID id) {
        return alerts.detail(id.toString());
    }

    // 记录处置依据，完成后不允许覆盖。
    @PostMapping(CostBudgetConstants.RESOLVE)
    CostAlertDetailVO resolve(Principal operator, @PathVariable UUID id, @Valid @RequestBody ResolveCostAlertDTO request) {
        return alerts.resolve(id.toString(), operator.getName(), request);
    }
}
