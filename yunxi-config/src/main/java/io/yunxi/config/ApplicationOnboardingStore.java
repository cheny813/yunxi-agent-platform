package io.yunxi.config;

import io.yunxi.definition.ApplicationClaimToken;
import io.yunxi.definition.ApplicationRegistrationRequest;
import io.yunxi.definition.ApplicationRegistrationStatus;
import java.util.List;
import java.util.Optional;

/**
 * 第三方应用自助接入申请单与一次性领取令牌的共享存储契约。
 *
 * <p>与 {@link ConfigCenter} 共用同一权威后端与版本栅栏，状态流转和令牌消费均为原子条件写，
 * 避免多实例并发下重复审批或重复领取。</p>
 */
public interface ApplicationOnboardingStore {

    /** 原子插入申请单；同 requestId 已存在时返回 false。 */
    boolean insertRequestIfAbsent(ApplicationRegistrationRequest request);

    /** 按申请单号直读申请单。 */
    Optional<ApplicationRegistrationRequest> getRequest(String requestId);

    /** 列示全部申请单（按创建时间倒序）。 */
    List<ApplicationRegistrationRequest> listRequests();

    /** 仅当当前状态等于期望状态时原子替换为已决策申请单；否则返回 false。 */
    boolean compareAndSetRequestStatus(String requestId, ApplicationRegistrationStatus expected,
            ApplicationRegistrationRequest updated);

    /** 保存或重签领取令牌（仅存 hash，不存明文）。 */
    void saveClaimToken(ApplicationClaimToken token);

    /** 按申请单号读取领取令牌。 */
    Optional<ApplicationClaimToken> getClaimToken(String requestId);

    /** 仅当令牌未消费且 hash 匹配时原子标记消费；否则返回 false。 */
    boolean consumeClaimToken(String requestId, String tokenHash);
}
