package io.yunxi.app.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;

import io.yunxi.app.admin.ApplicationCredentialAdminController.RotationKeyFactory;
import io.yunxi.app.admin.ApplicationOnboardingService.OnboardingException;
import io.yunxi.config.InMemoryConfigCenter;
import io.yunxi.definition.ApplicationCredential;
import io.yunxi.definition.ApplicationRegistrationRequest;
import io.yunxi.definition.ApplicationRegistrationStatus;
import io.yunxi.definition.ApplicationStatus;
import io.yunxi.definition.Tenant;
import io.yunxi.observability.AdminAuditEvent;
import io.yunxi.observability.AdminAuditSink;
import io.yunxi.runtime.tenant.TenantLifecycleService;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ApplicationOnboardingServiceTest {

    private InMemoryConfigCenter configCenter;
    private AdminAuditSink auditSink;
    private ApplicationOnboardingService service;
    private final List<AdminAuditEvent> events = new ArrayList<>();

    @BeforeEach
    void setUp() {
        configCenter = new InMemoryConfigCenter();
        configCenter.registerTenant(Tenant.active("tenant-a", "租户 A"));
        auditSink = mock(AdminAuditSink.class);
        org.mockito.Mockito.doAnswer(invocation -> {
            events.add(invocation.getArgument(0));
            return null;
        }).when(auditSink).emit(any(AdminAuditEvent.class));
        RotationKeyFactory keyFactory = new RotationKeyFactory() {
            private int seq = 1;
            @Override public String newKeyId() { return "key-" + seq; }
            @Override public String newSecret() { return "sk-live-secret-" + seq++; }
        };
        service = new ApplicationOnboardingService(configCenter,
                new TenantLifecycleService(configCenter), keyFactory, auditSink, 10L);
    }

    @Test
    void submitReturnsPendingWithoutTenantAndRejectsDuplicateWhilePending() {
        ApplicationOnboardingService.SubmitResult first = service.submit(new ApplicationOnboardingService.SubmitRequest(
                "partner-crm", "CRM", "ops@partner.example", "integration"));
        assertThat(first.status()).isEqualTo(ApplicationRegistrationStatus.PENDING);
        ApplicationRegistrationRequest stored = configCenter.getRequest(first.requestId()).orElseThrow();
        assertThat(stored.tenantId()).isNull();

        assertThatThrownBy(() -> service.submit(new ApplicationOnboardingService.SubmitRequest(
                "partner-crm", "CRM", "ops@partner.example", "integration")))
                .isInstanceOf(OnboardingException.class)
                .extracting(e -> ((OnboardingException) e).code())
                .isEqualTo(OnboardingException.Code.CONFLICT);
    }

    @Test
    void rejectedApplicationCanSubmitAgainWithoutRestart() {
        ApplicationOnboardingService.SubmitResult first = service.submit(new ApplicationOnboardingService.SubmitRequest(
                "partner-crm", "CRM", "ops@partner.example", "integration"));
        service.reject(first.requestId(), new ApplicationOnboardingService.RejectRequest("信息不完整"));
        ApplicationOnboardingService.SubmitResult second = service.submit(new ApplicationOnboardingService.SubmitRequest(
                "partner-crm", "CRM", "ops@partner.example", "补充材料"));
        assertThat(second.requestId()).isNotEqualTo(first.requestId());
        assertThat(configCenter.getRequest(first.requestId()).orElseThrow().status())
                .isEqualTo(ApplicationRegistrationStatus.REJECTED);
        assertThat(configCenter.getRequest(second.requestId()).orElseThrow().status())
                .isEqualTo(ApplicationRegistrationStatus.PENDING);
    }

    @Test
    void approveWithExistingTenantCreatesActiveApplicationAndClaimToken() {
        ApplicationOnboardingService.SubmitResult submitted = service.submit(
                new ApplicationOnboardingService.SubmitRequest("partner-crm", "CRM", "ops", "integration"));
        ApplicationOnboardingService.ApproveResult approved = service.approve(submitted.requestId(),
                new ApplicationOnboardingService.ApproveRequest("tenant-a", null, true));
        assertThat(approved.claimToken()).isNotBlank();
        assertThat(configCenter.getApplication("partner-crm").orElseThrow().status())
                .isEqualTo(ApplicationStatus.ACTIVE);
        assertThat(configCenter.getApplication("partner-crm").orElseThrow().endUserAssertionEnabled()).isTrue();
        assertThat(configCenter.listCredentials("partner-crm")).isEmpty();

        assertThatThrownBy(() -> service.approve(submitted.requestId(),
                new ApplicationOnboardingService.ApproveRequest("tenant-a", null, null)))
                .isInstanceOf(OnboardingException.class);
    }

    @Test
    void approveCanCreateTenantWhenRequested() {
        ApplicationOnboardingService.SubmitResult submitted = service.submit(
                new ApplicationOnboardingService.SubmitRequest("partner-erp", "ERP", "ops", "integration"));
        service.approve(submitted.requestId(),
                new ApplicationOnboardingService.ApproveRequest("tenant-new", "新租户", false));
        assertThat(configCenter.getTenant("tenant-new")).isPresent();
        assertThat(configCenter.getApplication("partner-erp").orElseThrow().tenantId()).isEqualTo("tenant-new");
    }

    @Test
    void claimIssuesCredentialOnceAndConsumesToken() {
        ApplicationOnboardingService.SubmitResult submitted = service.submit(
                new ApplicationOnboardingService.SubmitRequest("partner-crm", "CRM", "ops", "integration"));
        ApplicationOnboardingService.ApproveResult approved = service.approve(submitted.requestId(),
                new ApplicationOnboardingService.ApproveRequest("tenant-a", null, null));

        ApplicationOnboardingService.ClaimResult claimed = service.claim(submitted.requestId(),
                approved.claimToken());
        assertThat(claimed.appId()).isEqualTo("partner-crm");
        assertThat(claimed.secret()).startsWith("sk-live-secret-");
        List<ApplicationCredential> credentials = configCenter.listCredentials("partner-crm");
        assertThat(credentials).hasSize(1);
        assertThat(credentials.get(0).secretHash()).isNotEqualTo(claimed.secret());

        assertThatThrownBy(() -> service.claim(submitted.requestId(), approved.claimToken()))
                .isInstanceOf(OnboardingException.class)
                .extracting(e -> ((OnboardingException) e).code())
                .isEqualTo(OnboardingException.Code.CONFLICT);
    }

    @Test
    void claimBeforeApprovalIsRejected() {
        ApplicationOnboardingService.SubmitResult submitted = service.submit(
                new ApplicationOnboardingService.SubmitRequest("partner-crm", "CRM", "ops", "integration"));
        assertThatThrownBy(() -> service.claim(submitted.requestId(), "any-token"))
                .isInstanceOf(OnboardingException.class)
                .extracting(e -> ((OnboardingException) e).code())
                .isEqualTo(OnboardingException.Code.UNAUTHORIZED);
    }

    @Test
    void reissueInvalidatesOldTokenAndIsDeniedAfterClaim() {
        ApplicationOnboardingService.SubmitResult submitted = service.submit(
                new ApplicationOnboardingService.SubmitRequest("partner-crm", "CRM", "ops", "integration"));
        ApplicationOnboardingService.ApproveResult approved = service.approve(submitted.requestId(),
                new ApplicationOnboardingService.ApproveRequest("tenant-a", null, null));
        String reissued = service.reissueClaimToken(submitted.requestId());
        assertThat(reissued).isNotEqualTo(approved.claimToken());
        assertThatThrownBy(() -> service.claim(submitted.requestId(), approved.claimToken()))
                .isInstanceOf(OnboardingException.class);
        service.claim(submitted.requestId(), reissued);
        assertThatThrownBy(() -> service.reissueClaimToken(submitted.requestId()))
                .isInstanceOf(OnboardingException.class);
    }

    @Test
    void auditNeverContainsSecretOrClaimToken() {
        ApplicationOnboardingService.SubmitResult submitted = service.submit(
                new ApplicationOnboardingService.SubmitRequest("partner-crm", "CRM", "ops", "integration"));
        ApplicationOnboardingService.ApproveResult approved = service.approve(submitted.requestId(),
                new ApplicationOnboardingService.ApproveRequest("tenant-a", null, null));
        ApplicationOnboardingService.ClaimResult claimed = service.claim(submitted.requestId(),
                approved.claimToken());
        ArgumentCaptor<AdminAuditEvent> captor = ArgumentCaptor.forClass(AdminAuditEvent.class);
        org.mockito.Mockito.verify(auditSink, org.mockito.Mockito.atLeastOnce()).emit(captor.capture());
        String serialized = captor.getAllValues().toString();
        assertThat(serialized).doesNotContain(claimed.secret()).doesNotContain(approved.claimToken());
    }
}
