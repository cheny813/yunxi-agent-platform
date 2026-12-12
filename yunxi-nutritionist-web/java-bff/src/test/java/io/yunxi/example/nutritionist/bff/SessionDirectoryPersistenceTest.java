package io.yunxi.example.nutritionist.bff;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.yunxi.example.nutritionist.bff.SessionDirectory.SessionEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "yunxi.bff.appId=app-a",
                "yunxi.bff.keyId=primary",
                "yunxi.bff.secret=unit-test-secret",
                "yunxi.bff.session-store-path=${java.io.tmpdir}/nutritionist-bff-sessions-test.json"
        })
class SessionDirectoryPersistenceTest {

    @Autowired
    private SessionDirectory sessionDirectory;

    @Test
    void configuredJsonFileStoresAndReloadsSessionDirectory() throws Exception {
        Path path = Path.of(System.getProperty("java.io.tmpdir"), "nutritionist-bff-sessions-test.json");
        Files.deleteIfExists(path);
        try {
            sessionDirectory.upsert("app-a", "u-1", "sess-persist", "持久化标题");

            assertThat(Files.exists(path)).isTrue();
            BffProperties properties = new BffProperties();
            properties.setAppId("app-a");
            properties.setSessionStorePath(path.toString());
            SessionDirectory reloaded = new SessionDirectory(new ObjectMapper(), properties);
            assertThat(reloaded.list("app-a", "u-1"))
                    .extracting(SessionEntry::id)
                    .containsExactly("sess-persist");
            assertThat(reloaded.list("app-a", "u-1"))
                    .extracting(SessionEntry::title)
                    .containsExactly("持久化标题");
        } finally {
            Files.deleteIfExists(path);
        }
    }
}
