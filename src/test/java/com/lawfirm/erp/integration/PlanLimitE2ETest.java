package com.lawfirm.erp.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.lawfirm.erp.common.enums.FirmStatus;
import com.lawfirm.erp.common.storage.StorageQuotaService;
import com.lawfirm.erp.entity.User;
import com.lawfirm.erp.firm.entity.Firm;
import com.lawfirm.erp.firm.entity.FirmModule;
import com.lawfirm.erp.firm.repository.FirmModuleRepository;
import com.lawfirm.erp.firm.repository.FirmRepository;
import com.lawfirm.erp.firm.service.FirmModuleService;
import com.lawfirm.erp.modules.subscription.entity.FirmSubscription;
import com.lawfirm.erp.modules.subscription.entity.SubscriptionStatus;
import com.lawfirm.erp.modules.subscription.repository.FirmSubscriptionRepository;
import com.lawfirm.erp.rbac.entity.Role;
import com.lawfirm.erp.rbac.repository.RoleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end cover through the real HTTP layer for what a plan actually sells: active seats, active
 * cases and storage. Everything else — modules and permissions — is granted regardless of plan.
 *
 * <p>Firms here are created through the real Super Admin endpoint, so the assertions cover the whole
 * chain a customer hits on day one: firm row, roles with permissions, every module enabled, the
 * snapshotted limits, the storage quota, and the guards refusing the row after the limit.
 */
@Transactional
class PlanLimitE2ETest extends BaseIntegrationTest {

    private static final String FIRMS = "/api/v1/super-admin/firms";
    private static final String PLANS = "/api/v1/super-admin/plans";
    private static final String MATTERS = "/api/v1/firm/matters";
    private static final String EMPLOYEES = "/api/v1/firm/employees";
    private static final long GIB = 1024L * 1024L * 1024L;

    @Autowired private FirmRepository firmRepository;
    @Autowired private FirmModuleRepository firmModuleRepository;
    @Autowired private FirmModuleService firmModuleService;
    @Autowired private FirmSubscriptionRepository subscriptionRepository;
    @Autowired private StorageQuotaService storageQuotaService;
    @Autowired private RoleRepository roleRepository;

    private String saToken;

    @BeforeEach
    void setUpTokens() throws Exception {
        registerSuperAdmin("limit_e2e_sa", "limit.e2e.sa@testfirm.com", "Pass123!",
                "Limit E2E Super Admin", "9831110003", "test-super-admin-secret-key-12345");
        saToken = generateAccessToken(userRepository.findByUsername("limit_e2e_sa").orElseThrow());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Creating a firm with a plan
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Creating a firm on trial with a plan starts the trial, seeds everything and snapshots the limits")
    void createFirmOnTrialWithPlan() throws Exception {
        createPlan("LIMIT_TRIAL", 3, 2, GIB);

        MvcResult created = authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITTRIAL", true, "LIMIT_TRIAL", 14, null)));
        assertSuccess(created);

        Firm firm = firmRepository.findByLawFirmCode("LIMITTRIAL").orElseThrow();
        assertEquals(FirmStatus.TRIAL, firm.getStatus());
        assertTrue(firm.getIsTrial());
        assertEquals(14, firm.getTrialDays());
        assertCloseTo(LocalDateTime.now().plusDays(14 + 3), firm.getTrialExpiresAt());

        FirmSubscription subscription = subscriptionOf(firm);
        assertEquals(SubscriptionStatus.TRIAL, subscription.getStatus());
        assertEquals("LIMIT_TRIAL", subscription.getPlanCode());
        assertEquals(3, subscription.getMaxUsers());
        assertEquals(2, subscription.getMaxCases());
        assertEquals(GIB, subscription.getMaxStorageBytes());
        assertEquals(14, subscription.getTrialDays());
        assertEquals("NPR", subscription.getCurrency());

        assertEquals(GIB, storageQuotaService.usage(firm.getId()).quotaBytes());
        assertEquals(0, firmModuleRepository.findEnabledModulesByFirmId(firm.getId()).stream()
                .filter(row -> !Boolean.TRUE.equals(row.getIsTrial())).toList().size(),
                "every module must be enabled and marked as a trial row");

        MvcResult read = authGet(saToken, FIRMS + "/" + firm.getId() + "/trial");
        assertSuccess(read);
        JsonNode data = parseResponse(read).path("data");
        assertEquals(14, data.path("trialDays").asInt());
        assertEquals(3, data.path("maxUsers").asInt());
        assertEquals(2, data.path("maxCases").asInt());
        assertEquals(GIB, data.path("maxStorageBytes").asLong());
    }

    @Test
    @DisplayName("The brand-new admin can use a module-gated, permission-gated endpoint immediately")
    void newFirmAdminCanWorkOnDayOne() throws Exception {
        createPlan("LIMIT_DAYONE", 5, 5, GIB);
        assertSuccess(authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITDAYPONE", true, "LIMIT_DAYONE", 14, null))));

        String adminToken = adminTokenOf("LIMITDAYPONE");

        MvcResult matter = authPost(adminToken, MATTERS, apiRequest(matterBody("First matter")));
        assertSuccess(matter);
        MvcResult employee = authPost(adminToken, EMPLOYEES,
                apiRequest(employeeBody("LIMITDAYPONE", "dayone.emp", "dayone.emp@firm.com", "9800000001")));
        assertSuccess(employee);
    }

    @Test
    @DisplayName("Creating a paid firm on a yearly plan sets a one-year period and no trial flags")
    void createFirmOnYearlyPlan() throws Exception {
        createPlan("LIMIT_YEARLY", 5, 5, GIB);

        MvcResult created = authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITYEARLY", false, "LIMIT_YEARLY", null, "YEARLY")));
        assertSuccess(created);

        Firm firm = firmRepository.findByLawFirmCode("LIMITYEARLY").orElseThrow();
        assertEquals(FirmStatus.ACTIVE, firm.getStatus());
        assertFalse(Boolean.TRUE.equals(firm.getIsTrial()));
        // Builder must not drop the field initialiser: firms.logo_allowed is NOT NULL in the real schema.
        assertEquals(Boolean.FALSE, firm.getLogoAllowed(), "logo uploads must default off, never null");

        FirmSubscription subscription = subscriptionOf(firm);
        assertEquals(SubscriptionStatus.ACTIVE, subscription.getStatus());
        assertNull(subscription.getTrialDays(), "a paid firm has no trial length");
        assertCloseTo(LocalDateTime.now().plusYears(1), subscription.getEndsAt());
        assertEquals(5, subscription.getMaxUsers());
    }

    @Test
    @DisplayName("A firm created without a plan gets no subscription and keeps unlimited limits")
    void createFirmWithoutPlanIsUnlimited() throws Exception {
        assertSuccess(authPost(saToken, FIRMS, apiRequest(firmBody("LIMITNOPLAN", false, null, null, null))));

        Firm firm = firmRepository.findByLawFirmCode("LIMITNOPLAN").orElseThrow();
        assertTrue(subscriptionRepository.findByFirmId(firm.getId()).isEmpty());

        // Modules are still enabled by hand here, so the guard path is proven without a subscription.
        firmModuleService.enableAllForFirm(firm.getId(), false);
        String adminToken = adminTokenOf("LIMITNOPLAN");

        for (int i = 1; i <= 4; i++) {
            assertSuccess(authPost(adminToken, MATTERS, apiRequest(matterBody("Matter " + i))));
        }
        for (int i = 1; i <= 3; i++) {
            assertSuccess(authPost(adminToken, EMPLOYEES,
                    apiRequest(employeeBody("LIMITNOPLAN", "nolimit" + i,
                            "nolimit" + i + "@firm.com", "980000001" + i))));
        }

        assertEquals(404, authGet(saToken, FIRMS + "/" + firm.getId() + "/trial").getResponse().getStatus());
    }

    @Test
    @DisplayName("An unknown or inactive plan is refused and leaves no firm behind")
    void createFirmRejectsBadPlan() throws Exception {
        MvcResult unknown = authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITBADPLAN", true, "NO_SUCH_PLAN", 14, null)));
        assertEquals(404, unknown.getResponse().getStatus());
        assertTrue(parseResponse(unknown).path("message").asText().contains("Plan not found"));
        assertTrue(firmRepository.findByLawFirmCode("LIMITBADPLAN").isEmpty(),
                "a rejected plan must not leave a half-created firm");

        assertSuccess(authPost(saToken, PLANS, apiRequest(planBody("LIMIT_INACTIVE", 5, 5, GIB))));
        MvcResult plan = authGet(saToken, PLANS);
        String inactiveId = planIdOf(parseResponse(plan).path("data"), "LIMIT_INACTIVE");
        authPatch(saToken, PLANS + "/" + inactiveId + "/status", apiRequest(Map.of("isActive", false)));

        MvcResult inactive = authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITINACTIVE", true, "LIMIT_INACTIVE", 14, null)));
        assertBadRequest(inactive);
        assertTrue(parseResponse(inactive).path("message").asText().contains("not active"));
        assertTrue(firmRepository.findByLawFirmCode("LIMITINACTIVE").isEmpty());
    }

    @Test
    @DisplayName("A bad billing cycle or an out-of-range trial length is refused")
    void createFirmRejectsBadBillingAndTrialLength() throws Exception {
        createPlan("LIMIT_INPUT", 5, 5, GIB);

        MvcResult badCycle = authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITWEEKLY", true, "LIMIT_INPUT", 14, "WEEKLY")));
        assertBadRequest(badCycle);

        MvcResult tooLong = authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITLONG", true, "LIMIT_INPUT", 400, null)));
        assertBadRequest(tooLong);
        assertTrue(parseResponse(tooLong).path("message").asText().contains("between"));
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Case limit
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("The case limit blocks the next active matter, and closing or shelving one frees the slot")
    void caseLimitBlocksAndFrees() throws Exception {
        createPlan("LIMIT_CASES", 5, 2, GIB);
        assertSuccess(authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITCASES", true, "LIMIT_CASES", 14, null))));
        String token = adminTokenOf("LIMITCASES");

        String first = matterNumber(authPost(token, MATTERS, apiRequest(matterBody("Matter one"))));
        String second = matterNumber(authPost(token, MATTERS, apiRequest(matterBody("Matter two"))));
        assertNotNull(first);
        assertNotNull(second);

        MvcResult blocked = authPost(token, MATTERS, apiRequest(matterBody("Matter three")));
        assertBadRequest(blocked);
        assertTrue(parseResponse(blocked).path("message").asText().contains("Case limit reached: 2 of 2"));

        // Closing a matter frees the slot without deleting anything.
        assertSuccess(authPut(token, MATTERS + "/" + first, apiRequest(Map.of("status", "CLOSED"))));
        assertSuccess(authPost(token, MATTERS, apiRequest(matterBody("Matter three"))));

        // A dormant matter frees one too; the closed matter still counts as nothing.
        assertSuccess(authPut(token, MATTERS + "/" + second, apiRequest(Map.of("status", "DORMANT"))));
        assertSuccess(authPost(token, MATTERS, apiRequest(matterBody("Matter four"))));

        // Back to 2 active (three + four) — the next one is refused again.
        MvcResult again = authPost(token, MATTERS, apiRequest(matterBody("Matter five")));
        assertBadRequest(again);
        assertTrue(parseResponse(again).path("message").asText().contains("Case limit reached: 2 of 2"));
    }

    @Test
    @DisplayName("Court cases filed under an existing matter never consume extra slots")
    void appealUnderAnExistingMatterIsNotBlocked() throws Exception {
        createPlan("LIMIT_APPEAL", 5, 1, GIB);
        assertSuccess(authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITAPPEAL", true, "LIMIT_APPEAL", 14, null))));
        String token = adminTokenOf("LIMITAPPEAL");

        String matterNumber = matterNumber(authPost(token, MATTERS, apiRequest(matterBody("Appealed matter"))));

        Map<String, Object> appeal = new LinkedHashMap<>();
        appeal.put("courtLevel", "HIGH");
        appeal.put("courtName", "High Court");
        appeal.put("relationType", "APPEAL");
        appeal.put("filingDate", "2026-01-05");

        MvcResult added = authPost(token, MATTERS + "/" + matterNumber + "/court-cases", apiRequest(appeal));
        assertSuccess(added);

        // The case limit is still the one matter: a new matter is refused.
        assertBadRequest(authPost(token, MATTERS, apiRequest(matterBody("Another matter"))));
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Seat limit
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("The seat limit counts the firm admin, and deactivating a user frees a seat")
    void seatLimitCountsTheAdminAndFreesOnDeactivation() throws Exception {
        createPlan("LIMIT_SEATS", 2, 10, GIB);
        assertSuccess(authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITSEATS", true, "LIMIT_SEATS", 14, null))));
        String token = adminTokenOf("LIMITSEATS");

        MvcResult first = authPost(token, EMPLOYEES,
                apiRequest(employeeBody("LIMITSEATS", "seat.one", "seat.one@firm.com", "9800000101")));
        assertSuccess(first);

        MvcResult blocked = authPost(token, EMPLOYEES,
                apiRequest(employeeBody("LIMITSEATS", "seat.two", "seat.two@firm.com", "9800000102")));
        assertBadRequest(blocked);
        assertTrue(parseResponse(blocked).path("message").asText().contains("Seat limit reached: 2 of 2"),
                "the admin occupies one of the two seats");

        String firstEmployeeId = parseResponse(first).path("data").path("id").asText();
        assertSuccess(authPatch(token, EMPLOYEES + "/" + firstEmployeeId + "/toggle", null));

        assertSuccess(authPost(token, EMPLOYEES,
                apiRequest(employeeBody("LIMITSEATS", "seat.two", "seat.two@firm.com", "9800000102"))));

        // Re-activating an existing user is an update, not a create: it is never blocked.
        assertSuccess(authPatch(token, EMPLOYEES + "/" + firstEmployeeId + "/toggle", null));
    }

    @Test
    @DisplayName("A firm on an unlimited-seat plan is never blocked")
    void unlimitedSeatsNeverBlock() throws Exception {
        createPlan("LIMIT_SEATS_OFF", null, 10, GIB);
        assertSuccess(authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITSEATSOFF", true, "LIMIT_SEATS_OFF", 14, null))));
        String token = adminTokenOf("LIMITSEATSOFF");

        for (int i = 1; i <= 4; i++) {
            assertSuccess(authPost(token, EMPLOYEES,
                    apiRequest(employeeBody("LIMITSEATSOFF", "frees" + i,
                            "frees" + i + "@firm.com", "980000020" + i))));
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Firm-facing limits endpoint
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("A firm admin can read its own limits and live usage")
    void firmReadsItsOwnLimits() throws Exception {
        createPlan("LIMIT_READ", 2, 3, GIB);
        assertSuccess(authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITREAD", true, "LIMIT_READ", 14, null))));
        String token = adminTokenOf("LIMITREAD");

        MvcResult before = authGet(token, "/api/v1/firm/limits");
        assertSuccess(before);
        JsonNode data = parseResponse(before).path("data");
        assertEquals(2, data.path("maxUsers").asInt());
        assertEquals(3, data.path("maxCases").asInt());
        assertEquals(1, data.path("activeUsers").asInt(), "the admin counts as the first seat");
        assertEquals(0, data.path("activeCases").asInt());
        assertEquals(GIB, data.path("quotaBytes").asLong());
        assertFalse(data.path("unlimitedUsers").asBoolean());
        assertFalse(data.path("unlimitedStorage").asBoolean());

        assertSuccess(authPost(token, MATTERS, apiRequest(matterBody("Matter one"))));
        assertSuccess(authPost(token, MATTERS, apiRequest(matterBody("Matter two"))));

        MvcResult after = authGet(token, "/api/v1/firm/limits");
        assertEquals(2, parseResponse(after).path("data").path("activeCases").asInt());
    }

    @Test
    @DisplayName("A firm with no subscription reads unlimited limits, and the client portal is refused")
    void firmLimitsRespectsUnlimitedAndScope() throws Exception {
        assertSuccess(authPost(saToken, FIRMS, apiRequest(firmBody("LIMITUNLIM", false, null, null, null))));
        String adminToken = adminTokenOf("LIMITUNLIM");

        JsonNode data = parseResponse(authGet(adminToken, "/api/v1/firm/limits")).path("data");
        assertTrue(data.path("maxUsers").isNull());
        assertTrue(data.path("maxCases").isNull());
        assertTrue(data.path("unlimitedUsers").asBoolean());
        assertTrue(data.path("unlimitedCases").asBoolean());

        Firm firm = firmRepository.findByLawFirmCode("LIMITUNLIM").orElseThrow();
        Role clientRole = roleRepository.findByFirmIdAndRoleCode(firm.getId(), "CLIENT").orElseThrow();
        User client = createUser("lim_unlim_client", "lim.unlim.client@testfirm.com", "Pass123!",
                com.lawfirm.erp.common.enums.UserType.CLIENT, clientRole, firm);

        assertForbidden(authGet(generateAccessToken(client), "/api/v1/firm/limits"));
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Snapshot semantics
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @DisplayName("Editing the plan does not move a live firm's limits; converting does")
    void limitsFollowTheSnapshotNotThePlan() throws Exception {
        createPlan("LIMIT_SNAP", 5, 1, GIB);
        assertSuccess(authPost(saToken, FIRMS,
                apiRequest(firmBody("LIMITSNAP", true, "LIMIT_SNAP", 14, null))));
        String token = adminTokenOf("LIMITSNAP");

        assertSuccess(authPost(token, MATTERS, apiRequest(matterBody("Only matter"))));

        // The catalogue is edited after the sale.
        String planId = planIdOf(parseResponse(authGet(saToken, PLANS)).path("data"), "LIMIT_SNAP");
        Map<String, Object> edited = planBody("LIMIT_SNAP", 5, 50, GIB);
        edited.put("name", "Renamed plan");
        assertSuccess(authPut(saToken, PLANS + "/" + planId, apiRequest(edited)));

        MvcResult read = authGet(saToken, FIRMS + "/" + firmRepository.findByLawFirmCode("LIMITSNAP")
                .orElseThrow().getId() + "/trial");
        assertEquals(1, parseResponse(read).path("data").path("maxCases").asInt(),
                "the firm keeps what it was sold");
        assertBadRequest(authPost(token, MATTERS, apiRequest(matterBody("Blocked matter"))));

        // Buying a different plan refreshes the snapshot.
        createPlan("LIMIT_SNAP_BIG", 5, 50, GIB);
        assertSuccess(authPost(saToken, FIRMS + "/" + firmRepository.findByLawFirmCode("LIMITSNAP")
                        .orElseThrow().getId() + "/subscription/convert",
                apiRequest(Map.of("planCode", "LIMIT_SNAP_BIG", "billingCycle", "MONTHLY"))));

        assertSuccess(authPost(token, MATTERS, apiRequest(matterBody("Allowed after upgrade"))));
        assertEquals(50, parseResponse(authGet(saToken, FIRMS + "/"
                        + firmRepository.findByLawFirmCode("LIMITSNAP").orElseThrow().getId() + "/trial"))
                .path("data").path("maxCases").asInt());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Helpers
    // ═══════════════════════════════════════════════════════════════════════

    private void createPlan(String code, Integer maxUsers, Integer maxCases, Long maxStorage) throws Exception {
        assertSuccess(authPost(saToken, PLANS, apiRequest(planBody(code, maxUsers, maxCases, maxStorage))));
    }

    private Map<String, Object> planBody(String code, Integer maxUsers, Integer maxCases, Long maxStorage) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("name", "Limit " + code);
        body.put("monthlyPrice", 1000.00);
        body.put("maxUsers", maxUsers);
        body.put("maxCases", maxCases);
        body.put("maxStorageBytes", maxStorage);
        body.put("sortOrder", 99);
        return body;
    }

    private String planIdOf(JsonNode plans, String code) {
        for (JsonNode plan : plans) {
            if (code.equals(plan.path("code").asText())) {
                return plan.path("id").asText();
            }
        }
        throw new IllegalStateException("Plan not found in catalogue: " + code);
    }

    private Map<String, Object> firmBody(String code, boolean isTrial, String planCode,
                                         Integer trialDays, String billingCycle) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("lawFirmCode", code);
        body.put("name", "Limit " + code);
        body.put("adminUsername", code.toLowerCase() + "_admin");
        body.put("adminEmail", code.toLowerCase() + ".admin@testfirm.com");
        body.put("adminMobileNo", "9811" + String.format("%06d", Math.abs(code.hashCode()) % 1000000));
        body.put("adminPassword", "Pass123!");
        body.put("adminFullName", "Admin " + code);
        body.put("isTrial", isTrial);
        if (planCode != null) {
            body.put("planCode", planCode);
        }
        if (trialDays != null) {
            body.put("trialDays", trialDays);
        }
        if (billingCycle != null) {
            body.put("billingCycle", billingCycle);
        }
        return body;
    }

    private Map<String, Object> matterBody(String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("matterType", "CIVIL");
        body.put("title", title);
        body.put("originatingCourtLevel", "DISTRICT");
        body.put("courtName", "District Court, Kathmandu");
        return body;
    }

    private Map<String, Object> employeeBody(String firmCode, String username, String email, String mobile) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("email", email);
        body.put("mobileNo", mobile);
        body.put("password", "Pass123!");
        body.put("fullName", "Employee " + username);
        body.put("roleId", advocateRoleId(firmCode));
        return body;
    }

    private String advocateRoleId(String firmCode) {
        Firm firm = firmRepository.findByLawFirmCode(firmCode).orElseThrow();
        Role role = roleRepository.findByFirmIdAndRoleCode(firm.getId(), "ADVOCATE")
                .orElseThrow(() -> new IllegalStateException("ADVOCATE role was not cloned for " + firmCode));
        return role.getId().toString();
    }

    private String adminTokenOf(String firmCode) {
        Firm firm = firmRepository.findByLawFirmCode(firmCode).orElseThrow();
        User admin = userRepository.findFirmAdminsByFirmId(firm.getId()).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No firm admin for " + firmCode));
        return generateAccessToken(admin);
    }

    private String matterNumber(MvcResult result) throws Exception {
        assertSuccess(result);
        return parseResponse(result).path("data").path("matterNumber").asText();
    }

    private FirmSubscription subscriptionOf(Firm firm) {
        return subscriptionRepository.findByFirmId(firm.getId()).orElseThrow();
    }

    private void assertCloseTo(LocalDateTime expected, LocalDateTime actual) {
        assertNotNull(actual);
        long seconds = Math.abs(ChronoUnit.SECONDS.between(expected, actual));
        assertTrue(seconds <= 120, "expected " + expected + " but was " + actual);
    }

}
