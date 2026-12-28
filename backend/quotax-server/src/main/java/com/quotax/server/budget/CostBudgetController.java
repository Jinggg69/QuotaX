package com.quotax.server.budget;

import java.security.Principal;
import java.time.LocalDate;
import java.util.UUID;

import com.quotax.common.ApiPaths;
import com.quotax.common.CostBudgetConstants;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.CostBudgetDTO;
import com.quotax.pojo.dto.ResolveCostAlertDTO;
import com.quotax.pojo.vo.BudgetExecutionVO;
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
    private final BudgetExecutionService execution;

    // 注入日预算、预警处置和区间报表服务。
    CostBudgetController(CostBudgetService budgets, CostAlertService alerts, BudgetExecutionService execution) {
        this.budgets = budgets;
        this.alerts = alerts;
        this.execution = execution;
    }

    // 查询指定范围内的预算执行情况，不触发检查或写入。
    @GetMapping(CostBudgetConstants.EXECUTION)
    BudgetExecutionVO execution(@RequestParam LocalDate startDate, @RequestParam LocalDate endDate,
                                @RequestParam(required = false) String appId) {
        return execution.report(startDate, endDate, appId);
    }

    // 只读查看指定日期的预算使用情况，省略应用时查看共享预算。
    @GetMapping
    BudgetReportVO report(@RequestParam(required = false) LocalDate date,
                          @RequestParam(required = false) String appId) {
        return budgets.report(date, appId);
    }

    // 从指定版本向前查询同一应用或共享预算的变更。
    @GetMapping(CostBudgetConstants.HISTORY)
    CostBudgetHistoryVO history(@RequestParam(required = false) Integer throughVersion,
                                @RequestParam(required = false) String appId) {
        return budgets.history(throughVersion, appId);
    }

    // 修改指定范围的日预算并立即检查今天的费用。
    @PostMapping
    BudgetReportVO save(Principal operator, @Valid @RequestBody CostBudgetDTO request,
                        @RequestParam(required = false) String appId) {
        return budgets.save(operator.getName(), request, appId);
    }

    // 按范围手动检查指定日期，共享预算支持补查供应商账单。
    @PostMapping(CostBudgetConstants.CHECK)
    BudgetReportVO check(@RequestParam(required = false) LocalDate date,
                         @RequestParam(required = false) String appId) {
        return budgets.check(date, appId);
    }

    // 按应用、阅读及处理状态分页查看预警，默认显示全团队记录。
    @GetMapping(CostBudgetConstants.ALERTS)
    CostAlertPageVO alerts(@RequestParam(defaultValue = "false") boolean unreadOnly,
                           @RequestParam(defaultValue = "false") boolean unresolvedOnly,
                           @RequestParam(defaultValue = "1") int page,
                           @RequestParam(required = false) String appId) {
        return alerts.alerts(unreadOnly, unresolvedOnly, page, appId);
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
