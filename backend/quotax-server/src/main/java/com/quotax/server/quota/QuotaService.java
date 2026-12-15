package com.quotax.server.quota;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import com.quotax.common.ApiErrorCodes;
import com.quotax.common.QuotaConstants;
import com.quotax.pojo.dto.GrantDTO;
import com.quotax.pojo.dto.QuotaMutationDTO;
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
    private final Clock clock;

    // 注入额度账户访问接口和与账单共用的入账时钟。
    public QuotaService(QuotaMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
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

        Instant bookedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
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

    // 在当前事务中锁定共享额度账户并返回最新余额状态。
    public QuotaAccountEntity lockSharedAccount() {
        return requireAccount(mapper.findByIdForUpdate(QuotaConstants.SHARED_ACCOUNT_ID));
    }

    // 在已锁定共享账户的事务内预占冻结指定点数，并写入 RESERVE 流水。
    public QuotaMutationDTO reserve(QuotaAccountEntity account, String appId, String requestId, long reservedPoints) {
        if (reservedPoints < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCodes.INVALID_REQUEST, "预占点数不能为负数");
        }
        if (account.available() < reservedPoints) {
            throw new ApiException(HttpStatus.PAYMENT_REQUIRED, ApiErrorCodes.INSUFFICIENT_QUOTA, "共享账户可用额度不足");
        }
        long afterAvailable;
        long afterHeld;
        long afterVersion;
        try {
            afterAvailable = Math.subtractExact(account.available(), reservedPoints);
            afterHeld = Math.addExact(account.held(), reservedPoints);
            Math.addExact(afterAvailable, afterHeld);
            afterVersion = Math.incrementExact(account.version());
        } catch (ArithmeticException e) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.QUOTA_LIMIT_EXCEEDED, "预占后额度或版本超出上限");
        }
        return recordCallMutation(account, appId, requestId, QuotaConstants.RESERVE_ACTION, null,
                afterAvailable, afterHeld, afterVersion, 0L);
    }

    // 在已锁定共享账户的事务内扣除实扣点数并返还预占差额，写入 SETTLE 流水。
    public QuotaMutationDTO settle(QuotaAccountEntity account, String appId, String requestId,
                                   long reservedPoints, long chargedPoints) {
        if (reservedPoints < 0 || chargedPoints < 0 || chargedPoints > reservedPoints || account.held() < reservedPoints) {
            throw new IllegalStateException("无效的结算金额或冻结余额状态");
        }
        long afterAvailable;
        long afterHeld;
        long afterVersion;
        try {
            long refund = Math.subtractExact(reservedPoints, chargedPoints);
            afterAvailable = Math.addExact(account.available(), refund);
            afterHeld = Math.subtractExact(account.held(), reservedPoints);
            Math.addExact(afterAvailable, afterHeld);
            afterVersion = Math.incrementExact(account.version());
        } catch (ArithmeticException e) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.QUOTA_LIMIT_EXCEEDED, "结算后额度或版本超出上限");
        }
        return recordCallMutation(account, appId, requestId, QuotaConstants.SETTLE_ACTION, null,
                afterAvailable, afterHeld, afterVersion, chargedPoints);
    }

    // 在已锁定共享账户的事务内全额释放预占点数，写入 RELEASE 流水。
    public QuotaMutationDTO release(QuotaAccountEntity account, String appId, String requestId,
                                    long reservedPoints, String reason) {
        if (reservedPoints < 0 || account.held() < reservedPoints) {
            throw new IllegalStateException("无效的释放金额或冻结余额状态");
        }
        long afterAvailable;
        long afterHeld;
        long afterVersion;
        try {
            afterAvailable = Math.addExact(account.available(), reservedPoints);
            afterHeld = Math.subtractExact(account.held(), reservedPoints);
            Math.addExact(afterAvailable, afterHeld);
            afterVersion = Math.incrementExact(account.version());
        } catch (ArithmeticException e) {
            throw new ApiException(HttpStatus.CONFLICT, ApiErrorCodes.QUOTA_LIMIT_EXCEEDED, "释放后额度或版本超出上限");
        }
        return recordCallMutation(account, appId, requestId, QuotaConstants.RELEASE_ACTION, reason,
                afterAvailable, afterHeld, afterVersion, 0L);
    }

    // 更新共享账户可用与冻结额度并落库调用类流水记录。
    private QuotaMutationDTO recordCallMutation(QuotaAccountEntity account, String appId, String requestId,
                                                String action, String reason,
                                                long afterAvailable, long afterHeld, long afterVersion,
                                                long chargedPoints) {
        Instant bookedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String ledgerId = UUID.randomUUID().toString();
        QuotaLedgerEntity entry = new QuotaLedgerEntity(
                ledgerId, account.id(), appId, requestId, action,
                null, reason, null,
                account.available(), account.held(), account.version(),
                afterAvailable, afterHeld, afterVersion,
                chargedPoints, bookedAt, LocalDate.ofInstant(bookedAt, QuotaConstants.BOOKING_ZONE));
        mapper.updateBalance(account.id(), afterAvailable, afterHeld, afterVersion);
        mapper.insertEntry(entry);
        return new QuotaMutationDTO(ledgerId, bookedAt);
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
