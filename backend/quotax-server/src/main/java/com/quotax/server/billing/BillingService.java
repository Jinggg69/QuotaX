package com.quotax.server.billing;

import java.time.LocalDate;
import java.util.List;

import com.quotax.pojo.vo.BillVO;
import com.quotax.pojo.vo.BillLineVO;
import com.quotax.pojo.vo.CallVO;
import com.quotax.pojo.vo.UsageVO;
import com.quotax.server.web.ApiException;
import org.springframework.stereotype.Service;

@Service
public class BillingService {
    // 按应用、日期和调用状态查询用量。
    public List<UsageVO> usage(String appId, LocalDate date, CallVO.Status status) {
        throw ApiException.pending();
    }

    // 查询已生成的正式日账单列表。
    public List<BillVO> statements() {
        throw ApiException.pending();
    }

    // 汇总当日已入账用量和扣费以生成账单预览。
    public BillVO preview() {
        throw ApiException.pending();
    }

    // 查询指定入账日的账单明细及关联凭证。
    public List<BillLineVO> lines(LocalDate bookDay) {
        throw ApiException.pending();
    }
}
