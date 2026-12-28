package com.quotax.server.providerbilling;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

import com.quotax.common.ApiPaths;
import com.quotax.common.ProviderBillConstants;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.ProviderBillBatchDTO;
import com.quotax.pojo.dto.ProviderBillBatchRecheckDTO;
import com.quotax.pojo.dto.ProviderBillDTO;
import com.quotax.pojo.dto.ProviderBillReviewDTO;
import com.quotax.pojo.vo.ProviderBillAuditVO;
import com.quotax.pojo.vo.ProviderBillBatchRecheckVO;
import com.quotax.pojo.vo.ProviderBillBatchVO;
import com.quotax.pojo.vo.ProviderBillSummaryVO;
import com.quotax.pojo.vo.ProviderBillVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1 + ProviderBillConstants.PATH)
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class ProviderBillController {
    private final ProviderBillService bills;

    // 注入供应商账单服务。
    ProviderBillController(ProviderBillService bills) {
        this.bills = bills;
    }

    // 导入完整单日账单，并立即与本地成本快照核对。
    @PostMapping
    ProviderBillVO upload(Principal operator, @Valid @RequestBody ProviderBillDTO bill) {
        return bills.upload(operator.getName(), bill);
    }

    // 在一次事务中导入多个完整账单日，返回新增、未变更天数和每天的核对结果。
    @PostMapping(ProviderBillConstants.BATCH)
    ProviderBillBatchVO uploadBatch(Principal operator, @Valid @RequestBody ProviderBillBatchDTO batch) {
        return bills.uploadBatch(operator.getName(), batch);
    }

    // 按账单日范围查询概览，可仅查看仍有待处理差异的日期。
    @GetMapping
    List<ProviderBillSummaryVO> list(@RequestParam LocalDate startDate, @RequestParam LocalDate endDate,
                                     @RequestParam(defaultValue = "false") boolean openOnly) {
        return bills.list(startDate, endDate, openOnly);
    }

    // 按上海自然日只读检查漏导账单、用量变化和未处理差异。
    @GetMapping(ProviderBillConstants.AUDIT)
    ProviderBillAuditVO audit(@RequestParam LocalDate startDate, @RequestParam LocalDate endDate) {
        return bills.audit(startDate, endDate);
    }

    // 查询指定日期的当前或历史核对结果。
    @GetMapping(ProviderBillConstants.DAY)
    ProviderBillVO get(@PathVariable LocalDate date, @RequestParam(required = false) Integer version) {
        return bills.get(date, version);
    }

    // 按账期检查时的版本批量重核，任意日期已更新时整批停止。
    @PostMapping(ProviderBillConstants.BATCH_RECHECK)
    ProviderBillBatchRecheckVO recheckBatch(Principal operator, @Valid @RequestBody ProviderBillBatchRecheckDTO batch) {
        return bills.recheckBatch(operator.getName(), batch);
    }

    // 在待核验调用处理完毕后重新汇总当前账单。
    @PostMapping(ProviderBillConstants.RECHECK)
    ProviderBillVO recheck(Principal operator, @PathVariable LocalDate date) {
        return bills.recheck(operator.getName(), date);
    }

    // 记录运营人员对单个模型差异的确认依据。
    @PostMapping(ProviderBillConstants.REVIEW)
    ProviderBillVO review(Principal operator, @PathVariable LocalDate date,
                          @Valid @RequestBody ProviderBillReviewDTO review) {
        return bills.review(operator.getName(), date, review);
    }
}
