package io.yunxi.config.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.definition.IdentityLink;
import io.yunxi.definition.IdentityLinkStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 身份绑定 CSV 读取器契约：固定列序（tenantId,channel,externalUserKey,canonicalUserId[,status]）、
 * 表头跳过、引号字段、空行跳过、非法行带行号拒绝。
 */
class IdentityLinkCsvReaderTest {

    @TempDir
    Path tempDir;

    private List<IdentityLink> parse(String content) throws Exception {
        Path csv = tempDir.resolve("links.csv");
        Files.writeString(csv, content);
        return IdentityLinkCsvReader.read(csv);
    }

    @Test
    void parsesFourColumnRowsWithDefaultActiveStatus() throws Exception {
        List<IdentityLink> links = parse("""
                tenantId,channel,externalUserKey,canonicalUserId
                t1,dingtalk,wx-1,user-001
                t1,wecom,u-2,user-002
                """);

        assertEquals(2, links.size());
        assertEquals("user-001", links.get(0).canonicalUserId());
        assertEquals(IdentityLinkStatus.ACTIVE, links.get(0).status());
        assertEquals("dingtalk", links.get(0).channel());
    }

    @Test
    void parsesOptionalFifthStatusColumn() throws Exception {
        List<IdentityLink> links = parse("""
                tenantId,channel,externalUserKey,canonicalUserId,status
                t1,dingtalk,wx-1,user-001,DISABLED
                """);

        assertEquals(1, links.size());
        assertEquals(IdentityLinkStatus.DISABLED, links.get(0).status());
    }

    @Test
    void headerLineIsSkippedOnlyWhenFirstCellIsTenantId() throws Exception {
        List<IdentityLink> withHeader = parse("""
                tenantId,channel,externalUserKey,canonicalUserId
                t1,dingtalk,u1,user-001
                """);
        assertEquals(1, withHeader.size());

        List<IdentityLink> withoutHeader = parse("""
                t1,dingtalk,u1,user-001
                """);
        assertEquals(1, withoutHeader.size());
    }

    @Test
    void quotedFieldsMayContainCommasAndEscapedQuotes() throws Exception {
        List<IdentityLink> links = parse(
                "tenantId,channel,externalUserKey,canonicalUserId\n"
                + "t1,dingtalk,\"wx,1\",\"user \"\"one\"\"\"\n");

        assertEquals(1, links.size());
        assertEquals("wx,1", links.get(0).externalUserKey());
        assertEquals("user \"one\"", links.get(0).canonicalUserId());
    }

    @Test
    void blankLinesAreSkipped() throws Exception {
        List<IdentityLink> links = parse("""
                tenantId,channel,externalUserKey,canonicalUserId

                t1,dingtalk,u1,user-001

                """);

        assertEquals(1, links.size());
    }

    @Test
    void tooFewColumnsIsRejectedWithLineNumber() throws Exception {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> parse("tenantId,channel,externalUserKey,canonicalUserId\nt1,dingtalk,u1\n"));
        assertTrue(e.getMessage().contains("2"), "错误信息须携带行号，实际：" + e.getMessage());
    }

    @Test
    void unknownStatusIsRejectedWithLineNumber() throws Exception {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> parse("tenantId,channel,externalUserKey,canonicalUserId,status\n"
                        + "t1,dingtalk,u1,user-001,ARCHIVED\n"));
        assertTrue(e.getMessage().contains("2"), "错误信息须携带行号，实际：" + e.getMessage());
    }

    @Test
    void blankCoreFieldIsRejectedWithLineNumber() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> IdentityLinkCsvReader.parseLine(3, new String[] {"t1", "dingtalk", " ", "user-001"}));
        assertTrue(e.getMessage().contains("3"), "错误信息须携带行号，实际：" + e.getMessage());
    }

    @Test
    void unclosedQuoteIsRejectedWithLineNumber() throws Exception {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> parse("tenantId,channel,externalUserKey,canonicalUserId\n"
                        + "t1,dingtalk,\"wx-1,user-001\n"));
        assertTrue(e.getMessage().contains("2"), "引号未闭合错误同样须携带行号，实际：" + e.getMessage());
    }

    @Test
    void missingFileFailsWithClearMessage() {
        Path missing = tempDir.resolve("nope.csv");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> IdentityLinkCsvReader.read(missing));
        assertTrue(e.getMessage().contains(missing.toString()));
    }
}
