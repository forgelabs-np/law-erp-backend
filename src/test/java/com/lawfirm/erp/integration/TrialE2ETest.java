package com.lawfirm.erp.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.lawfirm.erp.common.enums.FirmStatus;
import com.lawfirm.erp.common.enums.UserType;
import com.lawfirm.erp.common.service.SystemConfigService;
import com.lawfirm.erp.common.storage.StorageQuotaService;
import com.lawfirm.erp.entity.User;
import com.lawfirm.erp.firm.entity.Firm;
import com.lawfirm.erp.firm.entity.FirmModule;
import com.lawfirm.erp.firm.repository.FirmModuleRepository;
import com.lawfirm.erp.modules.subscription.entity.FirmSubscription;
import com.lawfirm.erp.modules.subscription.entity.SubscriptionStatus;
import com.lawfirm.erp.modules.subscription.repository.FirmSubscriptionRepository;
import com.lawfirm.erp.modules.subscription.repository.PlanRepository;
import com.lawfirm.erp.rbac.entity.Module;
import com.lawfirm.erp.rbac.repository.ModuleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end coverage of the per-firm trial and subscription flow, driven over real HTTP with the
 * security chain active, plus assertions on the persisted rows so the side effects (modules, quota,
 * firm flags) are verified and not just the JSON.
 */
@Transactional
class TrialE2ETest extends BaseIntegrationTest {

    private static final String FIRMS = "/api/v1/super-admin/firms/";
    private static final String PLANS = "/api/v1/super-admin/plans";
    private static final long GIB = 1024L * 1024L * 1024L;

    @Autowired private ModuleRepository moduleRepository;
    @Autowired private FirmModuleRepository firmModuleRepository;
    @Autowired private FirmSubscriptionRepository subscriptionRepository;
    @Autowired private PlanRepository planRepository;
    @Autowired private StorageQuotaService storageQuotaService;
    @Autowired private SystemConfigService systemConfigService;

    private String saToken;
    private String firmAdminToken;

    @BeforeEach
    void setUpTokens() throws Exception {
        registerSuperAdmin("trial_e2e_sa", "trial.e2e.sa@testfirm.com", "Pass123!",
                "Trial E2E Super Admin", "9831110002", "test-super-admin-secret-key-12345");

        User superAdmin = userRepository.findByUsername("trial_e2e_sa").orElseThrow();
        saToken = generateAccessToken(superAdmin);

        Firm adminFirm = createFirm("TRIALADMIN", "Trial Admin Firm");
        User firmAdmin = createUser("triale2eadmin", "triale2eadmin@testfirm.com", "Pass123!",
                UserType.FIRM, getSystemRole("FIRM_ADMIN"), adminFirm);
        firmAdminToken = generateAccessToken(firmAdmin);
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Access control
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Every trial endpoint is closed to anonymous and firm users, and open to SUPER_ADMIN")
    void trialEndpointsRequireSuperAdmin() throws Exception {
        Firm firm = createFirm("TRIALACL", "Trial ACL Firm");
        String start = trialUrl(firm);
        String convert = convertUrl(firm);
        String extend = extendUrl(firm);

        assertEquals(401, mockGet(start).getResponse().getStatus());
        assertEquals(401, mockPost(start, apiRequest(trialBody("STARTER", 7))).getResponse().getStatus());
        assertEquals(401, mockPut(extend, apiRequest(Map.of("additionalDays", 7))).getResponse().getStatus());
        assertEquals(401, mockPost(convert, apiRequest(Map.of("planCode", "STARTER"))).getResponse().getStatus());

        assertForbidden(authGet(firmAdminToken, start));
        assertForbidden(authPost(firmAdminToken, start, apiRequest(trialBody("STARTER", 7))));
        assertForbidden(authPut(firmAdminToken, extend, apiRequest(Map.of("additionalDays", 7))));
        assertForbidden(authPost(firmAdminToken, convert, apiRequest(Map.of("planCode", "STARTER"))));

        assertSuccess(authPost(saToken, start, apiRequest(trialBody("STARTER", 7))));
    }

    @Test
    @DisplayName("An unknown firm id is a 404 on start and on read")
    void unknownFirmIsNotFound() throws Exception {
        String url = FIRMS + UUID.randomUUID() + "/trial";

        MvcResult start = authPost(saToken, url, apiRequest(trialBody("STARTER", 7)));
        assertEquals(404, start.getResponse().getStatus());
        assertTrue(parseResponse(start).path("message").asText().contains("Firm not found"));

        assertEquals(404, authGet(saToken, url).getResponse().getStatus());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Start: the custom-length requirement
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Any length the product asked for is honoured per firm: 7, 15, 30 and 60 days")
    void anyConfiguredLengthIsHonoured() throws Exception {
        int[] lengths = {7, 15, 30, 60};

        for (int days : lengths) {
            Firm firm = createFirm("TRIAL" + days, "Trial " + days);
            LocalDateTime before = LocalDateTime.now();

            MvcResult result = authPost(saToken, trialUrl(firm),
                    apiRequest(trialBody("STARTER", days)));
            assertSuccess(result);

            JsonNode data = parseResponse(result).path("data");
            assertEquals(days, data.path("trialDays").asInt());
            assertEquals("TRIAL", data.path("status").asText());
            assertCloseTo(before.plusDays(days), LocalDateTime.parse(data.path("trialEndsAt").asText()));

            FirmSubscription subscription = subscriptionOf(firm);
            assertEquals(days, subscription.getTrialDays());
            assertNotNull(subscription.getTrialStartedAt());
        }
    }

    @Test
    @DisplayName("Omitted body fields fall back to the configured defaults")
    void omittedFieldsUseConfiguredDefaults() throws Exception {
        Firm firm = createFirm("TRIALDEFAULT", "Trial Default Firm");

        MvcResult result = authPost(saToken, trialUrl(firm), apiRequest(new LinkedHashMap<>()));
        assertSuccess(result);

        JsonNode data = parseResponse(result).path("data");
        assertEquals("STARTER", data.path("planCode").asText());
        assertEquals(systemConfigService.trialDefaultDays(), data.path("trialDays").asInt());
    }

    @Test
    @DisplayName("The trial plan and the length bounds come from settings, not from code")
    void trialPolicyIsConfigurable() throws Exception {
        systemConfigService.setGlobal(SystemConfigService.KEY_TRIAL_PLAN_CODE, "PROFESSIONAL");

        Firm firm = createFirm("TRIALCFG", "Trial Config Firm");
        MvcResult result = authPost(saToken, trialUrl(firm), apiRequest(trialBody(null, 21)));
        assertSuccess(result);
        assertEquals("PROFESSIONAL", parseResponse(result).path("data").path("planCode").asText());

        systemConfigService.setGlobal(SystemConfigService.KEY_TRIAL_MAX_DAYS, "60");
        Firm capped = createFirm("TRIALCAP", "Trial Capped Firm");

        MvcResult tooLong = authPost(saToken, trialUrl(capped), apiRequest(trialBody("STARTER", 90)));
        assertBadRequest(tooLong);
        assertTrue(parseResponse(tooLong).path("message").asText().contains("between 1 and 60"));

        assertSuccess(authPost(saToken, trialUrl(capped), apiRequest(trialBody("STARTER", 60))));
    }

    @Test
    @DisplayName("Day values outside the bounds are rejected, never clamped")
    void dayBoundsRejected() throws Exception {
        Firm firm = createFirm("TRIALBOUNDS", "Trial Bounds Firm");

        assertBadRequest(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 0))));
        assertBadRequest(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", -5))));

        MvcResult tooLong = authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 400)));
        assertBadRequest(tooLong);
        assertTrue(parseResponse(tooLong).path("message").asText().contains("between"));

        assertEquals(0, firmModuleRepository.findByFirmId(firm.getId()).size(),
                "a rejected request must not touch the firm");
        assertTrue(subscriptionRepository.findByFirmId(firm.getId()).isEmpty());

        // The exact boundaries are allowed.
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 1))));
    }

    @Test
    @DisplayName("The maximum length itself is accepted")
    void maximumLengthIsAccepted() throws Exception {
        Firm firm = createFirm("TRIALMAX", "Trial Max Firm");

        MvcResult result = authPost(saToken, trialUrl(firm),
                apiRequest(trialBody("STARTER", systemConfigService.trialMaxDays())));
        assertSuccess(result);
        assertEquals(systemConfigService.trialMaxDays(),
                parseResponse(result).path("data").path("trialDays").asInt());
    }

    @Test
    @DisplayName("Unknown and inactive plans are refused with a clear message")
    void unknownAndInactivePlansAreRefused() throws Exception {
        Firm firm = createFirm("TRIALPLANS", "Trial Plans Firm");

        MvcResult unknown = authPost(saToken, trialUrl(firm), apiRequest(trialBody("GOLD_PLATINUM", 14)));
        assertEquals(404, unknown.getResponse().getStatus());
        assertTrue(parseResponse(unknown).path("message").asText().contains("Plan not found"));

        String inactiveId = createPlan("E2E_INACTIVE", null);
        authPatch(saToken, PLANS + "/" + inactiveId + "/status", apiRequest(Map.of("isActive", false)));

        MvcResult inactive = authPost(saToken, trialUrl(firm), apiRequest(trialBody("E2E_INACTIVE", 14)));
        assertBadRequest(inactive);
        assertTrue(parseResponse(inactive).path("message").asText().contains("not active"));

        assertEquals(FirmStatus.ACTIVE, firm.getStatus(), "the firm must not be left in a trial state");
    }

    @Test
    @DisplayName("A lowercase plan code is accepted, because the catalogue is upper case")
    void lowercasePlanCodeIsAccepted() throws Exception {
        Firm firm = createFirm("TRIALLOWER", "Trial Lower Firm");

        MvcResult result = authPost(saToken, trialUrl(firm), apiRequest(trialBody("starter", 10)));
        assertSuccess(result);
        assertEquals("STARTER", parseResponse(result).path("data").path("planCode").asText());
    }

    @Test
    @DisplayName("A private (invite-only) plan can still be granted as a trial")
    void privatePlanCanBeUsedForATrial() throws Exception {
        Map<String, Object> body = planBody("E2E_PRIVATETRIAL");
        body.put("isPublic", false);
        body.put("monthlyPrice", 3000.00);
        MvcResult created = authPost(saToken, PLANS, apiRequest(body));
        assertSuccess(created);

        Firm firm = createFirm("TRIALPRIVATE", "Trial Private Firm");
        MvcResult result = authPost(saToken, trialUrl(firm), apiRequest(trialBody("E2E_PRIVATETRIAL", 14)));

        assertSuccess(result);
        assertEquals("E2E_PRIVATETRIAL", parseResponse(result).path("data").path("planCode").asText());
    }

    @Test
    @DisplayName("A firm cannot be given a second trial while one is running")
    void ongoingTrialBlocksASecondStart() throws Exception {
        Firm firm = createFirm("TRIALONCE", "Trial Once Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 14))));

        MvcResult second = authPost(saToken, trialUrl(firm), apiRequest(trialBody("PROFESSIONAL", 30)));

        assertBadRequest(second);
        assertTrue(parseResponse(second).path("message").asText().contains("ongoing trial"));
        assertEquals(14, subscriptionOf(firm).getTrialDays(), "the running trial is untouched");
        assertEquals("STARTER", subscriptionOf(firm).getPlanCode());
    }

    @Test
    @DisplayName("A converted firm cannot start a new trial either")
    void activeSubscriptionBlocksANewTrial() throws Exception {
        Firm firm = createFirm("TRIALACTIVE", "Trial Active Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 14))));
        assertSuccess(authPost(saToken, convertUrl(firm), apiRequest(convertBody("STARTER", "MONTHLY"))));

        MvcResult second = authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 14)));

        assertBadRequest(second);
        assertEquals(SubscriptionStatus.ACTIVE, subscriptionOf(firm).getStatus());
    }

    @Test
    @DisplayName("An expired trial can be restarted on the same row, not duplicated")
    void expiredTrialIsRestartedInPlace() throws Exception {
        Firm firm = createFirm("TRIALRESTART", "Trial Restart Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 7))));

        FirmSubscription subscription = subscriptionOf(firm);
        subscription.setStatus(SubscriptionStatus.EXPIRED);
        subscription.setTrialEndsAt(LocalDateTime.now().minusDays(2));
        subscriptionRepository.save(subscription);

        MvcResult restarted = authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 30)));
        assertSuccess(restarted);

        List<FirmSubscription> rows = subscriptionRepository.findByStatus(SubscriptionStatus.TRIAL);
        assertEquals(1, rows.stream().filter(r -> r.getFirm().getId().equals(firm.getId())).toList().size(),
                "one subscription row per firm — a restart must not duplicate it");
        assertEquals(30, subscriptionOf(firm).getTrialDays());
        assertEquals(SubscriptionStatus.TRIAL, subscriptionOf(firm).getStatus());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Start: side effects (modules, quota, firm flags)
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Starting a trial enables every module, including child modules")
    void trialEnablesEveryModuleIncludingChildren() throws Exception {
        createPlan("E2E_CONFIG_PLAN", null);
        Firm firm = createFirm("TRIALMODS", "Trial Modules Firm");

        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("E2E_CONFIG_PLAN", 14))));

        assertTrue(isEnabled(firm, "CONFIGURATION"));
        assertTrue(isEnabled(firm, "GLOBAL_CONFIG"), "child modules must come along");
        assertTrue(isEnabled(firm, "FIRM_CONFIG"));
        assertTrue(isEnabled(firm, "BILLING"), "every plan grants every module");
        assertTrue(isTrialRow(firm, "CONFIGURATION"), "module rows must be marked as trial");
    }

    @Test
    @DisplayName("A plan never switches off a module the firm already had")
    void existingModulesAreNeverSwitchedOff() throws Exception {
        Firm firm = createFirm("TRIALSWITCH", "Trial Switch Firm");
        firmModuleRepository.save(FirmModule.builder()
                .firm(firm)
                .module(module("BILLING"))
                .isEnabled(true)
                .enabledAt(LocalDateTime.now())
                .isTrial(false)
                .build());
        assertTrue(isEnabled(firm, "BILLING"));

        createPlan("E2E_SMALL_PLAN", null);
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("E2E_SMALL_PLAN", 14))));

        assertTrue(isEnabled(firm, "BILLING"), "a plan must not disable an existing module");
        assertTrue(isEnabled(firm, "CASE_MANAGEMENT"));
        assertTrue(isTrialRow(firm, "BILLING"), "existing rows join the trial");
    }

    @Test
    @DisplayName("A trial on one firm never touches another firm's modules")
    void trialIsScopedToItsFirm() throws Exception {
        Firm trialled = createFirm("TRIALSCOPED", "Trial Scoped Firm");
        Firm untouched = createFirm("TRIALUNTOUCHED", "Trial Untouched Firm");
        firmModuleRepository.save(FirmModule.builder()
                .firm(untouched)
                .module(module("BILLING"))
                .isEnabled(true)
                .enabledAt(LocalDateTime.now())
                .isTrial(false)
                .build());

        createPlan("E2E_SCOPED_PLAN", null);
        assertSuccess(authPost(saToken, trialUrl(trialled), apiRequest(trialBody("E2E_SCOPED_PLAN", 14))));

        assertTrue(isEnabled(trialled, "CASE_MANAGEMENT"));
        assertTrue(isEnabled(trialled, "BILLING"), "a trial enables every module");
        assertFalse(isEnabled(untouched, "CASE_MANAGEMENT"), "a trial must not leak into another firm");
        assertTrue(isEnabled(untouched, "BILLING"));
        assertTrue(subscriptionRepository.findByFirmId(untouched.getId()).isEmpty());
    }

    @Test
    @DisplayName("The storage quota follows the plan, in bytes")
    void storageQuotaFollowsThePlan() throws Exception {
        createPlan("E2E_QUOTA_PLAN", 2 * GIB);
        Firm firm = createFirm("TRIALQUOTA", "Trial Quota Firm");

        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("E2E_QUOTA_PLAN", 14))));

        assertEquals(2 * GIB, storageQuotaService.usage(firm.getId()).quotaBytes());
        assertEquals(2 * GIB, parseResponse(authGet(saToken, trialUrl(firm)))
                .path("data").path("maxStorageBytes").asLong());
    }

    @Test
    @DisplayName("A plan with no storage limit gives unlimited quota, not the 5 GiB default")
    void unlimitedPlanGivesUnlimitedQuota() throws Exception {
        createPlan("E2E_UNLIMITED_PLAN", null);
        Firm firm = createFirm("TRIALUNLIMITED", "Trial Unlimited Firm");

        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("E2E_UNLIMITED_PLAN", 14))));

        assertEquals(StorageQuotaService.UNLIMITED, storageQuotaService.usage(firm.getId()).quotaBytes());
        assertTrue(storageQuotaService.usage(firm.getId()).unlimited());
    }

    @Test
    @DisplayName("The firm is flagged as a trial, and its expiry includes the grace window")
    void firmIsFlaggedAsTrialWithGrace() throws Exception {
        Firm firm = createFirm("TRIALFLAGS", "Trial Flags Firm");
        LocalDateTime before = LocalDateTime.now();

        MvcResult result = authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 30)));
        assertSuccess(result);
        JsonNode data = parseResponse(result).path("data");

        assertEquals(FirmStatus.TRIAL, firm.getStatus());
        assertTrue(firm.getIsTrial());
        assertEquals(30, firm.getTrialDays());
        assertNotNull(firm.getTrialStartedAt());

        LocalDateTime trialEndsAt = LocalDateTime.parse(data.path("trialEndsAt").asText());
        int grace = systemConfigService.trialGraceDays();
        assertCloseTo(before.plusDays(30), trialEndsAt);
        assertCloseTo(trialEndsAt.plusDays(grace), firm.getTrialExpiresAt());
        assertCloseTo(trialEndsAt.plusDays(grace), LocalDateTime.parse(data.path("graceEndsAt").asText()));
        assertTrue(data.path("endsAt").isNull(), "a trial has no paid period yet");
        assertTrue(data.path("daysRemaining").asLong() <= 30 && data.path("daysRemaining").asLong() >= 29);
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Read
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Reading a firm that never had a trial is a 404")
    void readingAFirmWithoutSubscriptionIsNotFound() throws Exception {
        Firm firm = createFirm("TRIALNONE", "Trial None Firm");

        MvcResult result = authGet(saToken, trialUrl(firm));

        assertEquals(404, result.getResponse().getStatus());
        assertTrue(parseResponse(result).path("message").asText().contains("No trial or subscription"));
    }

    @Test
    @DisplayName("The read returns the plan snapshot and the real dates")
    void readReturnsStartedTrial() throws Exception {
        Firm firm = createFirm("TRIALREAD", "Trial Read Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("PROFESSIONAL", 45))));

        MvcResult result = authGet(saToken, trialUrl(firm));
        assertSuccess(result);
        JsonNode data = parseResponse(result).path("data");

        assertEquals(firm.getId().toString(), data.path("firmId").asText());
        assertEquals("PROFESSIONAL", data.path("planCode").asText());
        assertEquals("Professional", data.path("planName").asText());
        assertEquals("TRIAL", data.path("status").asText());
        assertEquals(45, data.path("trialDays").asInt());
        assertEquals(15, data.path("maxUsers").asInt());
        assertTrue(data.path("maxCases").isNull(), "a plan without a case limit is unlimited");
        assertEquals(25 * GIB, data.path("maxStorageBytes").asLong());
        assertEquals("NPR", data.path("currency").asText());
        assertEquals(4999.00, data.path("monthlyPrice").asDouble(), 0.001);
        assertEquals(49990.00, data.path("yearlyPrice").asDouble(), 0.001);
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Extend
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Extending adds to the running end date and keeps both records in step")
    void extendAddsToTheCurrentEnd() throws Exception {
        Firm firm = createFirm("TRIALEXTEND", "Trial Extend Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 30))));
        LocalDateTime firstEnd = subscriptionOf(firm).getTrialEndsAt();

        MvcResult extended = authPut(saToken, extendUrl(firm), apiRequest(Map.of("additionalDays", 15)));
        assertSuccess(extended);

        FirmSubscription subscription = subscriptionOf(firm);
        assertEquals(45, subscription.getTrialDays());
        assertCloseTo(firstEnd.plusDays(15), subscription.getTrialEndsAt());
        assertCloseTo(subscription.getTrialEndsAt().plusDays(systemConfigService.trialGraceDays()),
                firm.getTrialExpiresAt());
        assertEquals(45, firm.getTrialDays());
    }

    @Test
    @DisplayName("Extending an expired trial restarts it from today")
    void extendRestartsAnExpiredTrial() throws Exception {
        Firm firm = createFirm("TRIALEXPIRED", "Trial Expired Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 7))));

        FirmSubscription subscription = subscriptionOf(firm);
        subscription.setStatus(SubscriptionStatus.EXPIRED);
        subscription.setTrialEndsAt(LocalDateTime.now().minusDays(10));
        subscriptionRepository.save(subscription);
        firm.setTrialExpiresAt(LocalDateTime.now().minusDays(7));
        firm.setStatus(FirmStatus.SUSPENDED);
        firmRepository.save(firm);

        assertSuccess(authPut(saToken, extendUrl(firm), apiRequest(Map.of("additionalDays", 7))));

        LocalDateTime now = LocalDateTime.now();
        assertCloseTo(now.plusDays(7), subscriptionOf(firm).getTrialEndsAt());
        assertEquals(SubscriptionStatus.TRIAL, subscriptionOf(firm).getStatus());
        assertEquals(FirmStatus.TRIAL, firm.getStatus(), "an extended trial must lift the suspension");
    }

    @Test
    @DisplayName("Extending rejects zero and negative days")
    void extendRejectsNonPositiveDays() throws Exception {
        Firm firm = createFirm("TRIALEXTENDBAD", "Trial Extend Bad Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 14))));
        LocalDateTime before = subscriptionOf(firm).getTrialEndsAt();

        assertBadRequest(authPut(saToken, extendUrl(firm), apiRequest(Map.of("additionalDays", 0))));
        assertBadRequest(authPut(saToken, extendUrl(firm), apiRequest(Map.of("additionalDays", -10))));

        assertEquals(before, subscriptionOf(firm).getTrialEndsAt());
    }

    @Test
    @DisplayName("Extending a firm that is not on trial is refused")
    void extendRejectsAConvertedFirm() throws Exception {
        Firm firm = createFirm("TRIALEXTENDACTIVE", "Trial Extend Active Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 14))));
        assertSuccess(authPost(saToken, convertUrl(firm), apiRequest(convertBody("STARTER", "MONTHLY"))));

        MvcResult result = authPut(saToken, extendUrl(firm), apiRequest(Map.of("additionalDays", 7)));

        assertBadRequest(result);
        assertTrue(parseResponse(result).path("message").asText().contains("not on trial"));
    }

    @Test
    @DisplayName("Extending a legacy trial firm with no subscription row still works")
    void extendWorksWithoutASubscriptionRow() throws Exception {
        Firm firm = createFirm("TRIALLEGACY", "Trial Legacy Firm");
        firm.setIsTrial(true);
        firm.setStatus(FirmStatus.TRIAL);
        firm.setTrialDays(7);
        firm.setTrialExpiresAt(LocalDateTime.now().plusDays(2));
        firmRepository.save(firm);

        MvcResult result = authPut(saToken, extendUrl(firm), apiRequest(Map.of("additionalDays", 5)));

        assertSuccess(result);
        assertEquals(12, firm.getTrialDays());
        assertTrue(subscriptionRepository.findByFirmId(firm.getId()).isEmpty());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Convert
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Converting to monthly activates the firm and clears every trial flag")
    void convertToMonthlyActivates() throws Exception {
        createPlan("E2E_MONTHLY_PLAN", null);
        Firm firm = createFirm("TRIALCONVERT", "Trial Convert Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("E2E_MONTHLY_PLAN", 30))));
        assertTrue(isTrialRow(firm, "CASE_MANAGEMENT"), "the trial must mark its module rows");
        LocalDateTime before = LocalDateTime.now();

        MvcResult result = authPost(saToken, convertUrl(firm),
                apiRequest(convertBody("E2E_MONTHLY_PLAN", "MONTHLY")));
        assertSuccess(result);

        JsonNode data = parseResponse(result).path("data");
        assertEquals("ACTIVE", data.path("status").asText());
        assertCloseTo(before.plusMonths(1), LocalDateTime.parse(data.path("endsAt").asText()));

        FirmSubscription subscription = subscriptionOf(firm);
        assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
        assertEquals(FirmStatus.ACTIVE, firm.getStatus());
        assertFalse(firm.getIsTrial());
        assertNull(firm.getTrialExpiresAt());
        assertTrue(isEnabled(firm, "CASE_MANAGEMENT"), "a paid plan keeps its modules on");
        assertFalse(isTrialRow(firm, "CASE_MANAGEMENT"), "module rows must stop being trial rows");
    }

    @Test
    @DisplayName("Converting to a bigger plan yearly keeps every module and sets a one-year period")
    void convertToYearlyKeepsEveryModule() throws Exception {
        createPlan("E2E_UPGRADE", 50 * GIB);
        Firm firm = createFirm("TRIALUPGRADE", "Trial Upgrade Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 15))));

        LocalDateTime before = LocalDateTime.now();
        MvcResult result = authPost(saToken, convertUrl(firm),
                apiRequest(convertBody("E2E_UPGRADE", "YEARLY")));
        assertSuccess(result);

        assertTrue(isEnabled(firm, "DOCUMENT_MANAGEMENT"));
        assertTrue(isEnabled(firm, "CASE_MANAGEMENT"), "converting to a bigger plan keeps everything on");
        assertEquals(50 * GIB, storageQuotaService.usage(firm.getId()).quotaBytes());
        assertCloseTo(before.plusYears(1),
                LocalDateTime.parse(parseResponse(result).path("data").path("endsAt").asText()));
    }

    @Test
    @DisplayName("Conversion rejects an unknown plan, an inactive plan and a bad billing cycle")
    void convertRejectsBadInput() throws Exception {
        Firm firm = createFirm("TRIALCONVERTBAD", "Trial Convert Bad Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 14))));

        assertEquals(404, authPost(saToken, convertUrl(firm),
                apiRequest(convertBody("NOT_A_PLAN", "MONTHLY"))).getResponse().getStatus());

        String inactiveId = createPlan("E2E_INACTIVE_CONVERT", null);
        authPatch(saToken, PLANS + "/" + inactiveId + "/status", apiRequest(Map.of("isActive", false)));
        MvcResult inactive = authPost(saToken, convertUrl(firm),
                apiRequest(convertBody("E2E_INACTIVE_CONVERT", "MONTHLY")));
        assertBadRequest(inactive);
        assertTrue(parseResponse(inactive).path("message").asText().contains("not active"));

        MvcResult badCycle = authPost(saToken, convertUrl(firm),
                apiRequest(convertBody("STARTER", "WEEKLY")));
        assertBadRequest(badCycle);
        assertTrue(parseResponse(badCycle).path("message").asText().contains("MONTHLY or YEARLY"));

        assertEquals(SubscriptionStatus.TRIAL, subscriptionOf(firm).getStatus(),
                "failed conversions must leave the trial running");
    }

    @Test
    @DisplayName("Converting without any trial is a 404")
    void convertRequiresASubscription() throws Exception {
        Firm firm = createFirm("TRIALCONVERTNONE", "Trial Convert None Firm");

        MvcResult result = authPost(saToken, convertUrl(firm), apiRequest(convertBody("STARTER", "MONTHLY")));

        assertEquals(404, result.getResponse().getStatus());
        assertTrue(parseResponse(result).path("message").asText().contains("No trial or subscription"));
    }

    @Test
    @DisplayName("Converting again replaces the period instead of stacking it")
    void convertingAgainReplacesThePeriod() throws Exception {
        Firm firm = createFirm("TRIALCONVERTAGAIN", "Trial Convert Again Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 14))));
        assertSuccess(authPost(saToken, convertUrl(firm), apiRequest(convertBody("STARTER", "MONTHLY"))));

        LocalDateTime before = LocalDateTime.now();
        assertSuccess(authPost(saToken, convertUrl(firm), apiRequest(convertBody("PROFESSIONAL", "YEARLY"))));

        FirmSubscription subscription = subscriptionOf(firm);
        assertEquals("PROFESSIONAL", subscription.getPlanCode());
        assertCloseTo(before.plusYears(1), subscription.getEndsAt());
        assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Contracts the frontend depends on
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Plan payloads no longer carry trialDays anywhere, and an old payload is still accepted")
    void planPayloadsAreFreeOfTrialDays() throws Exception {
        MvcResult catalogue = mockGet("/api/v1/plans");
        assertSuccess(catalogue);
        for (JsonNode plan : parseResponse(catalogue).path("data")) {
            assertFalse(plan.has("trialDays"), "the public catalogue must not advertise a plan trial length");
        }

        MvcResult adminList = authGet(saToken, PLANS);
        assertSuccess(adminList);
        for (JsonNode plan : parseResponse(adminList).path("data")) {
            assertFalse(plan.has("trialDays"));
        }

        // A stale frontend that still sends trialDays must not fail.
        Map<String, Object> stale = planBody("E2E_STALE_FIELD");
        stale.put("trialDays", 14);
        MvcResult created = authPost(saToken, PLANS, apiRequest(stale));
        assertSuccess(created);
        assertFalse(parseResponse(created).path("data").has("trialDays"));
    }

    @Test
    @DisplayName("A suspended firm that is given a trial is switched back to TRIAL")
    void trialOnSuspendedFirmReactivatesIt() throws Exception {
        Firm firm = createFirm("TRIALSUSPENDED", "Trial Suspended Firm");
        firm.setStatus(FirmStatus.SUSPENDED);
        firmRepository.save(firm);

        MvcResult result = authPost(saToken, trialUrl(firm), apiRequest(trialBody("STARTER", 7)));

        assertSuccess(result);
        assertEquals(FirmStatus.TRIAL, firm.getStatus());
    }

    @Test
    @DisplayName("A plan a firm is subscribed to cannot be deleted, by the API or by the database")
    void deletingAPlanInUseIsBlocked() throws Exception {
        createPlan("E2E_IN_USE", null);
        Firm firm = createFirm("TRIALINUSE", "Trial In Use Firm");
        assertSuccess(authPost(saToken, trialUrl(firm), apiRequest(trialBody("E2E_IN_USE", 14))));

        var plan = planRepository.findByCode("E2E_IN_USE").orElseThrow();

        MvcResult viaApi = authDelete(saToken, PLANS + "/" + plan.getId());
        assertBadRequest(viaApi);
        assertTrue(parseResponse(viaApi).path("message").asText().contains("in use"));
        assertTrue(planRepository.findByCode("E2E_IN_USE").isPresent(), "the plan must survive");

        // The foreign key is the last line of defence if anything ever bypasses the service.
        planRepository.delete(plan);
        assertThrows(DataAccessException.class, planRepository::flush,
                "firm_subscriptions.plan_id must keep a sold plan alive");
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Helpers
    // ═══════════════════════════════════════════════════════════════════════

    private String trialUrl(Firm firm) {
        return FIRMS + firm.getId() + "/trial";
    }

    private String extendUrl(Firm firm) {
        return FIRMS + firm.getId() + "/extend-trial";
    }

    private String convertUrl(Firm firm) {
        return FIRMS + firm.getId() + "/subscription/convert";
    }

    private Map<String, Object> trialBody(String planCode, Integer days) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (planCode != null) body.put("planCode", planCode);
        if (days != null) body.put("days", days);
        return body;
    }

    private Map<String, Object> convertBody(String planCode, String billingCycle) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("planCode", planCode);
        body.put("billingCycle", billingCycle);
        return body;
    }

    private Map<String, Object> planBody(String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("name", "E2E " + code);
        body.put("monthlyPrice", 1000.00);
        body.put("maxUsers", 5);
        body.put("sortOrder", 99);
        return body;
    }

    private String createPlan(String code, Long maxStorageBytes) throws Exception {
        Map<String, Object> body = planBody(code);
        if (maxStorageBytes != null) {
            body.put("maxStorageBytes", maxStorageBytes);
        }

        MvcResult created = authPost(saToken, PLANS, apiRequest(body));
        assertSuccess(created);
        return parseResponse(created).path("data").path("id").asText();
    }

    private Module module(String code) {
        return moduleRepository.findByCode(code)
                .orElseThrow(() -> new IllegalStateException("Module not seeded: " + code));
    }

    private FirmSubscription subscriptionOf(Firm firm) {
        return subscriptionRepository.findByFirmId(firm.getId()).orElseThrow();
    }

    private boolean isEnabled(Firm firm, String moduleCode) {
        return firmModuleRepository.findByFirmId(firm.getId()).stream()
                .anyMatch(row -> moduleCode.equals(row.getModule().getCode())
                        && Boolean.TRUE.equals(row.getIsEnabled()));
    }

    private boolean isTrialRow(Firm firm, String moduleCode) {
        return firmModuleRepository.findByFirmId(firm.getId()).stream()
                .anyMatch(row -> moduleCode.equals(row.getModule().getCode())
                        && Boolean.TRUE.equals(row.getIsTrial()));
    }

    private void assertCloseTo(LocalDateTime expected, LocalDateTime actual) {
        assertNotNull(actual);
        long seconds = Math.abs(ChronoUnit.SECONDS.between(expected, actual));
        assertTrue(seconds <= 120, "expected " + expected + " but was " + actual);
    }

    private MvcResult mockGet(String url) throws Exception {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url))
                .andReturn();
    }

    private MvcResult mockPost(String url, Object body) throws Exception {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post(url)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andReturn();
    }

    private MvcResult mockPut(String url, Object body) throws Exception {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put(url)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andReturn();
    }
}
