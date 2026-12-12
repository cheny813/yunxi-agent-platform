package io.yunxi.example.nutritionist.bff;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class BffPropertiesValidationTest {

    @Test
    void missingCredentialsAreRejected() {
        BffProperties properties = new BffProperties();

        assertThatThrownBy(properties::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("YUNXI_BFF_APP_ID")
                .hasMessageContaining("YUNXI_BFF_KEY_ID")
                .hasMessageContaining("YUNXI_BFF_SECRET");
    }

    @Test
    void completeCredentialsAreAccepted() {
        BffProperties properties = new BffProperties();
        properties.setAppId("app-a");
        properties.setKeyId("primary");
        properties.setSecret("unit-test-secret");

        assertThatCode(properties::validate).doesNotThrowAnyException();
    }
}
