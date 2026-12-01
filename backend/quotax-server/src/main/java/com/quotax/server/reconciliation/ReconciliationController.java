package com.quotax.server.reconciliation;

import java.security.Principal;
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

    // 返回运营管理台的对账差异列表。
    @GetMapping
    List<DifferenceVO> differences() {
        return service.differences();
    }

    // 由当前运营人员发起指定差异的处理操作。
    @PostMapping("/{id}/actions")
    DifferenceVO act(Principal operator, @PathVariable String id,
                                         @Valid @RequestBody ActionDTO action) {
        return service.act(operator.getName(), id, action);
    }
}
