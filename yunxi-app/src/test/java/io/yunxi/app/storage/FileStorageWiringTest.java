package io.yunxi.app.storage;

import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.filesystem.remote.store.InMemoryStore;
import io.yunxi.intelligence.muse.storage.BaseStoreSkillContentStore;
import io.yunxi.intelligence.muse.storage.LocalSkillContentStore;
import io.yunxi.intelligence.muse.storage.S3BaseStore;
import io.yunxi.intelligence.muse.storage.SkillContentStore;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件存储装配验证：一处配置 {@code yunxi.file-storage.*} 决定唯一 BaseStore 与技能存储实现。
 */
class FileStorageWiringTest {

    @Nested
    @SpringBootTest(classes = TestApp.class,
            properties = {"yunxi.file-storage.backend=local"})
    class Local {
        @Autowired private BaseStore baseStore;
        @Autowired private SkillContentStore skillContentStore;

        @Test
        void localUsesInMemoryBaseStore() {
            assertTrue(baseStore instanceof InMemoryStore, "local 后端须用 InMemoryStore");
            assertTrue(skillContentStore instanceof LocalSkillContentStore);
        }
    }

    @Nested
    @SpringBootTest(classes = TestApp.class, properties = {
            "yunxi.file-storage.backend=s3",
            "yunxi.file-storage.bucket=test-bucket",
            "yunxi.file-storage.endpoint=http://localhost:9000",
            "yunxi.file-storage.access-key=test",
            "yunxi.file-storage.secret-key=test"})
    class S3 {
        @Autowired private BaseStore baseStore;
        @Autowired private SkillContentStore skillContentStore;

        @Test
        void s3SharesOneBaseStoreAcrossAllFileFeatures() {
            assertTrue(baseStore instanceof S3BaseStore, "s3 后端须用 S3BaseStore");
            assertTrue(skillContentStore instanceof BaseStoreSkillContentStore, "技能正文须复用统一 BaseStore");
        }
    }

    /** 只导入统一配置，验证它单独就能产出全部依赖。 */
    @EnableAutoConfiguration
    @Import(FileStorageConfiguration.class)
    static class TestApp { }
}
