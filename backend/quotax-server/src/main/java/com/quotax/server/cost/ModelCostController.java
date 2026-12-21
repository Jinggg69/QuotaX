package com.quotax.server.cost;

import java.time.LocalDate;
import java.util.List;

import com.quotax.common.ApiPaths;
import com.quotax.common.ModelCostConstants;
import com.quotax.common.SecurityConstants;
import com.quotax.pojo.dto.ModelPriceDTO;
import com.quotax.pojo.vo.CostAnalysisVO;
import com.quotax.pojo.vo.CostReportVO;
import com.quotax.pojo.vo.ModelPriceVO;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(ApiPaths.ADMIN_V1 + ModelCostConstants.PATH)
@SecurityRequirement(name = SecurityConstants.OPERATOR_SESSION_SCHEME)
class ModelCostController {
    private final ModelCostService costs;
    private final CostAnalysisService analysis;

    // 注入每日成本、调价与区间分析服务。
    ModelCostController(ModelCostService costs, CostAnalysisService analysis) {
        this.costs = costs;
        this.analysis = analysis;
    }

    // 按上海调用日范围查询运营仪表盘，不缓存应用消费数据。
    @GetMapping(ModelCostConstants.ANALYSIS_PATH)
    ResponseEntity<CostAnalysisVO> analysis(@RequestParam LocalDate startDate, @RequestParam LocalDate endDate,
            @RequestParam(required = false) String appId, @RequestParam(required = false) String modelName) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(analysis.analyze(startDate, endDate, appId, modelName));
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
