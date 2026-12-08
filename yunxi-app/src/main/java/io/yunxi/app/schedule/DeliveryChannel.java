package io.yunxi.app.schedule;

import io.yunxi.definition.AgentSpec;
import io.yunxi.runtime.Settle;

/**
 * 调度结果投递通道 SPI：每次调度触发收敛后，执行体把（调度段配置，终态）逐通道交给已装配的实现；
 * 通道自己从调度段认领自己的配置键（如 webhook 通道读 {@code schedule.webhookUrl()}），目标未配置
 * 时静默跳过、发送失败 fail-observable（内部消化，不抛给调度执行）。
 *
 * <p>内建实现为 {@link WebhookDeliveryChannel}（群机器人 webhook）；将来原生渠道回写等新投递形态
 * 实现本接口装配即可，不改动调度执行体。</p>
 */
public interface DeliveryChannel {

    /** 通道逻辑名（可观测与排障标识）。 */
    String name();

    /**
     * 投递一次调度终态；目标未配置即跳过，失败内部消化（fail-observable），不抛出。
     */
    void deliver(AgentSpec.ScheduleConfig schedule, Settle settle);
}
