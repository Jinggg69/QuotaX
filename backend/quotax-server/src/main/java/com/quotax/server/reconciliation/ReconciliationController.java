package com.quotax.server.reconciliation;

import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

import com.quotax.common.ApiPaths;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.ActionDTO;
import com.quotax.pojo.vo.DifferenceVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1 + "/recon-diffs")
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class ReconciliationController {
    private final ReconciliationService service;

    // 注入处理对账差异的服务。
    ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    // 返回运营管理台的对账差异列表，支持按状态筛选。
    @GetMapping
    List<DifferenceVO> differences(@RequestParam(required = false) String status) {
        return service.differences(status);
    }

    // 手动触发一次对账扫描并返回最新差异列表，可指定单个入账日。
    @PostMapping("/scan")
    List<DifferenceVO> scan(@RequestParam(required = false) LocalDate date) {
        return service.scan(date);
    }

    // 由当前运营人员发起指定差异的处理操作。
    @PostMapping("/{id}/actions")
    DifferenceVO act(Principal operator, @PathVariable String id,
                     @Valid @RequestBody ActionDTO action) {
        return service.act(operator.getName(), id, action);
    }
}
