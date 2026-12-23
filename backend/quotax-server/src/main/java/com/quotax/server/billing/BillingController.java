package com.quotax.server.billing;

import java.time.LocalDate;
import java.util.List;

import com.quotax.common.ApiPaths;
import com.quotax.common.BillingConstants;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.vo.BillVO;
import com.quotax.pojo.vo.BillLineVO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.pojo.vo.OverviewVO;
import com.quotax.pojo.vo.UsageVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1)
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class BillingController {
    private final BillingService billing;

    // 注入处理用量及日账单的服务。
    BillingController(BillingService billing) {
        this.billing = billing;
    }

    // 返回工作台的调用概况、入账趋势和近期调用。
    @GetMapping(BillingConstants.OVERVIEW_PATH)
    OverviewVO overview() {
        return billing.overview();
    }

    // 接收应用、日期和状态筛选条件并返回用量记录。
    @GetMapping("/usage")
    List<UsageVO> usage(@RequestParam(required = false) String appId,
            @RequestParam(required = false) LocalDate date, @RequestParam(required = false) CallVO.Status status) {
        return billing.usage(appId, date, status);
    }

    // 返回已生成的日账单列表（含草稿与已发布）。
    @GetMapping("/statements")
    List<BillVO> statements() {
        return billing.statements();
    }

    // 返回当天的账单预览。
    @GetMapping("/statements/preview")
    BillVO preview() {
        return billing.preview();
    }

    // 返回指定入账日的账单明细。
    @GetMapping("/statements/{date}/lines")
    List<BillLineVO> lines(@PathVariable LocalDate date) {
        return billing.lines(date);
    }

    // 为已结束的入账日手动出账，重复调用返回已有账单。
    @PostMapping("/statements/{date}/generate")
    BillVO generate(@PathVariable LocalDate date) {
        return billing.generate(date);
    }
}
