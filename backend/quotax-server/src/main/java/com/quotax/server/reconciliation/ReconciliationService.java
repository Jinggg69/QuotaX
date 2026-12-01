package com.quotax.server.reconciliation;

import java.util.List;

import com.quotax.pojo.dto.ActionDTO;
import com.quotax.pojo.vo.DifferenceVO;
import com.quotax.server.web.ApiException;
import org.springframework.stereotype.Service;

@Service
public class ReconciliationService {
    // 查询对账差异及其关联证据。
    public List<DifferenceVO> differences() {
        throw ApiException.pending();
    }

    // 处理运营人员提交的对账差异操作并返回处理结果。
    public DifferenceVO act(String operator, String id, ActionDTO action) {
        throw ApiException.pending();
    }
}
