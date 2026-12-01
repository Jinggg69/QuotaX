package com.quotax.server.quota;

import java.time.LocalDate;
import java.util.List;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.GrantDTO;
import com.quotax.pojo.vo.BalanceVO;
import com.quotax.pojo.vo.GrantResultVO;
import com.quotax.pojo.vo.LedgerEntryVO;
import com.quotax.server.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class QuotaService {
    private final QuotaMapper mapper;

    // 注入额度账户的数据库访问接口。
    public QuotaService(QuotaMapper mapper) {
        this.mapper = mapper;
    }

    // 查询共享额度账户的可用点数、冻结点数和余额版本。
    public BalanceVO balance() {
        var account = mapper.findById(QuotaConstants.SHARED_ACCOUNT_ID);
        if (account == null) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                    ApiErrorCodes.QUOTA_ACCOUNT_NOT_FOUND, "共享额度账户未初始化");
        }
        return new BalanceVO(
                Long.toString(account.available()),
                Long.toString(account.held()),
                Long.toString(account.version()));
    }

    // 按操作号幂等发放额度，在同一事务中更新余额并记录发放流水。
    public GrantResultVO grant(String operator, GrantDTO grant) {
        // TODO: Apply once per operationId and record the operator and the balance change.
        throw ApiException.pending();
    }

    // 按应用和入账日期查询额度流水，返回每笔变更前后的余额快照。
    public List<LedgerEntryVO> ledger(String appId, LocalDate date) {
        throw ApiException.pending();
    }
}
