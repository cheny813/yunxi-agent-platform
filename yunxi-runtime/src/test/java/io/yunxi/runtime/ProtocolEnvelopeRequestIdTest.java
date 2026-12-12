package io.yunxi.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ProtocolEnvelopeRequestIdTest {

    @Test
    void carriesCallerSuppliedRequestId() {
        ProtocolEnvelope envelope = new ProtocolEnvelope("web", "task-1", "req-1");

        assertThat(envelope.requestId()).isEqualTo("req-1");
    }

    @Test
    void twoArgumentConstructorGeneratesDistinctNonBlankRequestIds() {
        ProtocolEnvelope first = new ProtocolEnvelope("web", null);
        ProtocolEnvelope second = new ProtocolEnvelope("web", null);

        assertThat(first.requestId()).isNotBlank();
        assertThat(second.requestId()).isNotBlank();
        assertThat(first.requestId()).isNotEqualTo(second.requestId());
    }
}
