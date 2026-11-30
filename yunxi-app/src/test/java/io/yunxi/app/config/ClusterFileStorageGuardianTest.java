package io.yunxi.app.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.yunxi.app.storage.FileStorageProperties;
import org.junit.jupiter.api.Test;

class ClusterFileStorageGuardianTest {

    private final ClusterFileStorageGuardian guardian = new ClusterFileStorageGuardian();

    @Test
    void clusterWithLocalBackendIsRejected() {
        FileStorageProperties props = new FileStorageProperties();
        props.setBackend("local");

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> guardian.check("cluster", props));
        assertTrue(ex.getMessage().contains("s3"), "error must tell user to configure s3/cos");
        assertTrue(ex.getMessage().contains("cos"), "error must mention both s3 and cos");
    }

    @Test
    void clusterWithBlankBackendIsRejected() {
        FileStorageProperties props = new FileStorageProperties();
        props.setBackend("");

        assertThrows(IllegalStateException.class, () -> guardian.check("cluster", props));
    }

    @Test
    void clusterWithS3BackendPasses() {
        FileStorageProperties props = new FileStorageProperties();
        props.setBackend("s3");
        assertDoesNotThrow(() -> guardian.check("cluster", props));
    }

    @Test
    void clusterWithCosBackendPasses() {
        FileStorageProperties props = new FileStorageProperties();
        props.setBackend("cos");
        assertDoesNotThrow(() -> guardian.check("cluster", props));
    }

    @Test
    void standaloneWithAnyBackendPasses() {
        for (String backend : new String[] {"local", "s3", "cos", ""}) {
            FileStorageProperties props = new FileStorageProperties();
            props.setBackend(backend);
            assertDoesNotThrow(() -> guardian.check("standalone", props), "backend=" + backend);
        }
    }
}
