package com.quotax.server.gateway;

import com.quotax.common.ApiPaths;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.DemoCallDTO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.server.web.ApiException;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1 + "/demo/calls")
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class DemoController {
    // 接收运营人员选定应用、路由和场景的演示调用。
    @PostMapping
    CallVO submit(@Valid @RequestBody DemoCallDTO call) {
        // TODO: Enable only in demo mode and resolve the selected application before dispatch.
        throw ApiException.pending();
    }
}
