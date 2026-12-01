package com.quotax.server.quota;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

import com.quotax.common.ApiPaths;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.GrantDTO;
import com.quotax.pojo.vo.BalanceVO;
import com.quotax.pojo.vo.GrantResultVO;
import com.quotax.pojo.vo.LedgerEntryVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1)
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class QuotaController {
    private final QuotaService quotaService;

    // 注入处理共享账户余额和流水的服务。
    QuotaController(QuotaService quotaService) {
        this.quotaService = quotaService;
    }

    // 返回共享账户的可用点数、冻结点数和余额版本。
    @GetMapping("/quota")
    BalanceVO balance() {
        return quotaService.balance();
    }

    // 以当前运营人员的身份提交额度发放。
    @PostMapping("/grants")
    GrantResultVO grant(Principal operator, @Valid @RequestBody GrantDTO grant) {
        return quotaService.grant(operator.getName(), grant);
    }

    // 按应用和入账日期筛选额度流水。
    @GetMapping("/ledger")
    List<LedgerEntryVO> ledger(@RequestParam(required = false) String appId,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return quotaService.ledger(appId, date);
    }
}
