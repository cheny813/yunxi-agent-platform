package io.yunxi.observability;

import java.time.Instant;

/**
 * 可观测平面。ISO-8601 时刻的定宽字符串化工具：纳秒固定 9 位右补零。
 *
 * <p>本平面的 JDBC 存储把时刻存为字符串列，SQL 用同格式字典序比较与排序。
 * {@link Instant#toString()} 是变长精度（整秒无小数、纳秒按 3 位组截尾输出），
 * 而 {@code '.'(0x2E) < 'Z'(0x5A)}——变长格式下 {@code ...:00.500Z} 的字典序反而
 * 小于 {@code ...:00Z}，整秒查询边界会漏掉该秒内带小数的记录，同秒混精度排序也会错序。
 * 定宽格式保证「字典序 = 时间序」，落库侧与查询边界侧必须统一经本工具格式化。</p>
 */
public final class IsoTimestamps {

    private IsoTimestamps() {
    }

    /** 定宽 ISO-8601 字符串：整秒部分定长 + 固定 9 位纳秒小数，字典序与时间序严格一致。 */
    public static String fixedWidth(Instant instant) {
        if (instant == null) {
            return null;
        }
        // 整秒 Instant（nano=0）的 toString 恒为 yyyy-MM-ddTHH:mm:ssZ 定长形态。
        String wholeSecond = Instant.ofEpochSecond(instant.getEpochSecond()).toString();
        return wholeSecond.substring(0, wholeSecond.length() - 1)
                + '.' + String.format("%09d", instant.getNano()) + 'Z';
    }
}
