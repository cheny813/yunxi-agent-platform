package io.yunxi.app.shard;

/**
 * 本实例稳定身份（instanceKey）。基于通用 Environment 计算 {@code app-host-port}，
 * 不依赖任何可选集成是否启用。
 */
public interface InstanceIdentity {

    /** 返回本实例稳定身份键（如 {@code yunxi-myhost-8080}）。 */
    String instanceKey();
}
