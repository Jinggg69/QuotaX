package com.quotax.server.cost;

import java.time.LocalDate;
import java.util.List;

import com.quotax.common.ApiPaths;
import com.quotax.common.ModelCostConstants;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.ModelPriceDTO;
import com.quotax.pojo.vo.CostReportVO;
import com.quotax.pojo.vo.ModelPriceVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1 + ModelCostConstants.PATH)
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class ModelCostController {
    private final ModelCostService costs;

    // 注入模型成本查询和调价服务。
    ModelCostController(ModelCostService costs) {
        this.costs = costs;
    }

    // 按上海调用日、应用及请求模型查询人民币估算。
    @GetMapping
    CostReportVO report(@RequestParam LocalDate date, @RequestParam(required = false) String appId,
                        @RequestParam(required = false) String modelName, @RequestParam(defaultValue = "1") int page) {
        return costs.report(date, appId, modelName, page);
    }

    // 获取 DeepSeek 人民币价格版本。
    @GetMapping("/prices")
    List<ModelPriceVO> prices() {
        return costs.prices();
    }

    // 发布未来生效的完整峰谷价。
    @PostMapping("/prices")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void add(@Valid @RequestBody ModelPriceDTO price) {
        costs.add(price);
    }
}
