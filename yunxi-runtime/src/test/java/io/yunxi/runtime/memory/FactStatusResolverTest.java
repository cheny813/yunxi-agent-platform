package io.yunxi.runtime.memory;

import static org.assertj.core.api.Assertions.assertThat;

import io.yunxi.runtime.memory.FactStatusResolver.Claim;
import io.yunxi.runtime.memory.FactStatusResolver.Resolved;
import io.yunxi.runtime.memory.FactStatusResolver.Source;
import io.yunxi.runtime.memory.FactStatusResolver.Status;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 通用事实声明状态机契约：并存、覆盖、待澄清、纠错与双时间轴盖章。 */
class FactStatusResolverTest {

    @Test
    void distinctContextsCoexistAsCurrent() {
        List<Resolved> resolved = FactStatusResolver.resolve(List.of(
                claim("u|父亲|女儿|家庭", Source.USER, "2026-12-20", "是"),
                claim("u|丈夫|妻子|家庭", Source.USER, "2026-12-21", "是"),
                claim("u|儿子|父母|家庭", Source.USER, "2026-12-22", "是")),
                "2026-12-22");

        assertThat(resolved).allSatisfy(r -> assertThat(r.status()).isEqualTo(Status.CURRENT));
    }

    @Test
    void newerSourceWinsAndOlderFactIsSupersededWithBiTemporalStamp() {
        List<Resolved> resolved = FactStatusResolver.resolve(List.of(
                claim("u|居住城市||生活", Source.INFERRED, "2026-01-01", "北京"),
                claim("u|居住城市||生活", Source.USER, "2026-12-22", "上海")),
                "2026-12-22");

        assertThat(resolved.get(0).status()).isEqualTo(Status.SUPERSEDED);
        assertThat(resolved.get(0).invalidAt()).isEqualTo("2026-12-22");
        assertThat(resolved.get(0).expiredAt()).isEqualTo("2026-12-22");
        assertThat(resolved.get(1).status()).isEqualTo(Status.CURRENT);
    }

    @Test
    void sameSourceWithoutExplicitNegationStaysContested() {
        List<Resolved> resolved = FactStatusResolver.resolve(List.of(
                claim("u|宠物||家庭", Source.USER, "2026-12-21", "猫"),
                claim("u|宠物||家庭", Source.USER, "2026-12-22", "狗")),
                "2026-12-22");

        assertThat(resolved).allSatisfy(r -> assertThat(r.status()).isEqualTo(Status.CONTESTED));
    }

    @Test
    void correctionExplicitlySupersedesPreviousFact() {
        List<Resolved> resolved = FactStatusResolver.resolve(List.of(
                claim("u|父亲|女儿|家庭", Source.USER, "2026-12-20", "是"),
                claim("u|父亲|女儿|家庭", Source.USER, "2026-12-22", "否").withCorrection(true)),
                "2026-12-22");

        assertThat(resolved.get(0).status()).isEqualTo(Status.SUPERSEDED);
        assertThat(resolved.get(1).status()).isEqualTo(Status.CURRENT);
    }

    @Test
    void parsesStructuredClaimLine() {
        Claim claim = FactStatusResolver.parse(
                "- [claim] key=u|父亲|女儿|家庭 source=USER stated=2026-12-22 valid=2026-12-22 value=是");

        assertThat(claim).isNotNull();
        assertThat(claim.key()).isEqualTo("u|父亲|女儿|家庭");
        assertThat(claim.source()).isEqualTo(Source.USER);
        assertThat(claim.value()).isEqualTo("是");
    }

    private static Claim claim(String key, Source source, String validAt, String value) {
        return new Claim(key, source, validAt, validAt, value, false, "- [claim] key=" + key);
    }
}
