package io.yunxi.runtime.middleware;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 韧性阈值运行时持有者：管理端热调整的作用层。
 *
 * <p>{@link ResilienceMiddleware} 每次模型调用 / 工具执行读 {@link #get()} 当前值，持有方
 * （应用平面的片段装载器）经 {@link #set(ResilienceThresholds)} 运行期换值即对后续调用生效，
 * 不重建中间件、不断在途调用。
 */
public final class ResilienceThresholdsHolder {

    /** 当前生效阈值；set 为原子引用替换，读取方无锁。 */
    private final AtomicReference<ResilienceThresholds> current;

    /** 以初始阈值构造持有者。 */
    public ResilienceThresholdsHolder(ResilienceThresholds initial) {
        this.current = new AtomicReference<>(Objects.requireNonNull(initial, "initial"));
    }

    /** 返回当前生效阈值（不可变 record）。 */
    public ResilienceThresholds get() {
        return current.get();
    }

    /** 原子替换当前生效阈值（热调整入口）。 */
    public void set(ResilienceThresholds thresholds) {
        current.set(Objects.requireNonNull(thresholds, "thresholds"));
    }
}
