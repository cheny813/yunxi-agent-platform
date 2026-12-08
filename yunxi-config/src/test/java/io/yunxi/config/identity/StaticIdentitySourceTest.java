package io.yunxi.config.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.yunxi.definition.IdentityLink;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 静态身份源契约：命名、CSV 委托解析、文件缺失 fail-fast。 */
class StaticIdentitySourceTest {

    @TempDir
    Path tempDir;

    @Test
    void exposesConfiguredName() throws Exception {
        Path csv = tempDir.resolve("links.csv");
        Files.writeString(csv, "tenantId,channel,externalUserKey,canonicalUserId\nt1,dingtalk,u1,user-001\n");

        StaticIdentitySource source = new StaticIdentitySource("corp-directory", csv);

        assertEquals("corp-directory", source.name());
    }

    @Test
    void fetchParsesCsvIntoIdentityLinks() throws Exception {
        Path csv = tempDir.resolve("links.csv");
        Files.writeString(csv, """
                tenantId,channel,externalUserKey,canonicalUserId
                t1,dingtalk,u1,user-001
                t2,wecom,u2,user-002
                """);

        StaticIdentitySource source = new StaticIdentitySource("static", csv);

        List<IdentityLink> links = source.fetch();
        assertEquals(2, links.size());
        assertEquals("user-002", links.get(1).canonicalUserId());
    }

    @Test
    void fetchRereadsFileOnEveryCall() throws Exception {
        Path csv = tempDir.resolve("links.csv");
        Files.writeString(csv, "tenantId,channel,externalUserKey,canonicalUserId\nt1,dingtalk,u1,user-001\n");
        StaticIdentitySource source = new StaticIdentitySource("static", csv);
        assertEquals(1, source.fetch().size());

        Files.writeString(csv, "tenantId,channel,externalUserKey,canonicalUserId\nt1,dingtalk,u1,user-001\n"
                + "t1,dingtalk,u2,user-002\n");

        assertEquals(2, source.fetch().size(), "每次 fetch 都须重读文件（通讯录可更新后重导）");
    }

    @Test
    void missingFileFailsFast() {
        StaticIdentitySource source = new StaticIdentitySource("static", tempDir.resolve("nope.csv"));

        assertThrows(IllegalStateException.class, source::fetch);
    }
}
