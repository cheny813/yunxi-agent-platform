package io.yunxi.runtime.tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;

/**
 * {@link CallIdentity} 作为 Authentication principal 的身份契约测试。
 *
 * <p>CallIdentity 以 record 直接充当过滤器落定的 principal。Spring Security 的
 * {@code AbstractAuthenticationToken.getName()} 对非 {@code Principal} 的 principal 返回
 * {@code toString()}——若 CallIdentity 未实现 {@code AuthenticatedPrincipal}，所有经
 * {@code getName()} 消费身份的路径（协议 userId 归一、管理端 operator）都会拿到
 * {@code "CallIdentity[tenantId=..., userId=...]"} 垃圾串。</p>
 */
class CallIdentityPrincipalNameTest {

    private static final CallIdentity IDENTITY = new CallIdentity("tenant-a", "u-42", "app-1");

    /** principal 名必须是 userId 本体，而不是 record toString 串。 */
    @Test
    void getNameReturnsUserId_notRecordToString() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                IDENTITY, null, List.of(new SimpleGrantedAuthority("ROLE_PLATFORM")));
        assertEquals("u-42", auth.getName(), "principal 名必须归一为 userId，供协议身份与审计消费");
    }

    /** Bearer 过滤器的 PreAuthenticatedAuthenticationToken 同契约。 */
    @Test
    void preAuthenticatedTokenNameReturnsUserId() {
        Authentication auth = new PreAuthenticatedAuthenticationToken(
                IDENTITY, null, List.of(new SimpleGrantedAuthority("ROLE_PLATFORM")));
        assertEquals("u-42", auth.getName());
    }

    /** userId 缺失时 principal 名为 null，消费方按「无有效主体」降级，不得吐 toString 串。 */
    @Test
    void missingUserIdYieldsNullName() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                new CallIdentity("tenant-a", null, "app-1"), null, List.of());
        assertNull(auth.getName());
    }

    /** 与 UserDetails 平台用户同构：principal 名语义统一为「已认证主体名」。 */
    @Test
    void userDetailsPrincipalStillBehavesTheSame() {
        Authentication auth = new UsernamePasswordAuthenticationToken(
                User.withUsername("admin").password("x").roles("PLATFORM").build(), null, List.of());
        assertEquals("admin", auth.getName());
        assertInstanceOf(org.springframework.security.core.AuthenticatedPrincipal.class, IDENTITY,
                "CallIdentity 必须实现 AuthenticatedPrincipal，使 getName() 走 principal.getName() 分支");
    }
}
