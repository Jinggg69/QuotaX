package com.quotax.server.quota;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.GrantDTO;
import com.quotax.pojo.entity.QuotaAccountEntity;
import com.quotax.pojo.entity.QuotaLedgerEntity;
import com.quotax.pojo.vo.BalanceVO;
import com.quotax.pojo.vo.GrantResultVO;
import com.quotax.pojo.vo.LedgerEntryVO;
import com.quotax.server.web.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class QuotaService {
    private final QuotaMapper mapper;

    // 注入额度账户的数据库访问接口。
    public QuotaService(QuotaMapper mapper) {
        this.mapper = mapper;
    }

    // 查询共享额度账户的可用点数、冻结点数和余额版本。
    public BalanceVO balance() {
        QuotaAccountEntity account = requireAccount(mapper.findById(QuotaConstants.SHARED_ACCOUNT_ID));
        return toBalance(account.available(), account.held(), account.version());
    }

    // 按操作号幂等发放额度，在同一事务中更新余额并记录发放流水。
    @Transactional
    public GrantResultVO grant(String operator, GrantDTO grant) {
        long points = parseGrantPoints(grant.points());
        QuotaAccountEntity account = requireAccount(mapper.findByIdForUpdate(QuotaConstants.SHARED_ACCOUNT_ID));
        QuotaLedgerEntity existing = mapper.findEntryForUpdate(account.id(), QuotaConstants.GRANT_ACTION, grant.operationId());
        if (existing != null) {
            if (existing.grantPoints() != points || !existing.reason().equals(grant.reason())) {
                throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.GRANT_CONFLICT, "操作号已用于不同的额度发放");
            }
            return grantResult(existing);
        }

        long available;
        long version;
        try {
            available = Math.addExact(account.available(), points);
            Math.addExact(available, account.held());
            version = Math.incrementExact(account.version());
        } catch (ArithmeticException e) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.QUOTA_LIMIT_EXCEEDED, "发放后额度或版本超出上限");
        }

        Instant bookedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        QuotaLedgerEntity entry = new QuotaLedgerEntity(
                UUID.randomUUID().toString(), account.id(), null, grant.operationId(), QuotaConstants.GRANT_ACTION,
                operator, grant.reason(), points, account.available(), account.held(), account.version(),
                available, account.held(), version, 0, bookedAt, LocalDate.ofInstant(bookedAt, QuotaConstants.BOOKING_ZONE));
        mapper.updateAvailable(account.id(), available, version);
        mapper.insertEntry(entry);
        return grantResult(entry);
    }

    // 按应用和入账日期查询额度流水，返回每笔变更前后的余额快照。
    public List<LedgerEntryVO> ledger(String appId, LocalDate date) {
        return mapper.findEntries(QuotaConstants.SHARED_ACCOUNT_ID, appId, date).stream()
                .map(QuotaService::toLedgerEntry)
                .toList();
    }

    // 确认数据库已初始化共享额度账户。
    private static QuotaAccountEntity requireAccount(QuotaAccountEntity account) {
        if (account == null) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR,
                    ApiErrorCodes.QUOTA_ACCOUNT_NOT_FOUND, "共享额度账户未初始化");
        }
        return account;
    }

    // 将发放点数解析为有效的正整数。
    private static long parseGrantPoints(String input) {
        long points;
        try {
            points = Long.parseLong(input);
        } catch (NumberFormatException e) {
            points = 0;
        }
        if (points <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "发放点数必须是有效的正整数");
        }
        return points;
    }

    // 从发放流水构造固定的发放凭证，供首次响应和重试共用。
    private static GrantResultVO grantResult(QuotaLedgerEntity entry) {
        return new GrantResultVO(entry.reference(), entry.id(),
                toBalance(entry.afterAvailable(), entry.afterHeld(), entry.afterVersion()));
    }

    // 将流水及其变更前后的余额快照转换为接口响应。
    private static LedgerEntryVO toLedgerEntry(QuotaLedgerEntity entry) {
        return new LedgerEntryVO(entry.id(), entry.reference(), entry.action(),
                toBalance(entry.beforeAvailable(), entry.beforeHeld(), entry.beforeVersion()),
                toBalance(entry.afterAvailable(), entry.afterHeld(), entry.afterVersion()),
                Long.toString(entry.chargedPoints()), entry.bookedAt(), entry.bookDay());
    }

    // 将点数和版本转换为接口使用的十进制字符串。
    private static BalanceVO toBalance(long available, long held, long version) {
        return new BalanceVO(Long.toString(available), Long.toString(held), Long.toString(version));
    }
}
