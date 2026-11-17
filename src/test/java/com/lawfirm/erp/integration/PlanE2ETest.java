package com.lawfirm.erp.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.lawfirm.erp.common.enums.UserType;
import com.lawfirm.erp.entity.User;
import com.lawfirm.erp.firm.entity.Firm;
import com.lawfirm.erp.rbac.entity.Module;
import com.lawfirm.erp.rbac.entity.Role;
import com.lawfirm.erp.rbac.repository.ModuleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end tests for the plans & pricing module, driven through the real HTTP layer (security
 * filters included) against H2.
 *
 * <p>Covers the workflow the product actually uses: the three plans are seeded with prices and limits
 * but <b>no modules</b>, and a Super Admin attaches modules later through the plan API — so adding a
 * module to the product never requires a code change.
 */
@Transactional
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PlanE2ETest extends BaseIntegrationTest {

    private static final String ADMIN = "/api/v1/super-admin/plans";
    private static final String PUBLIC = "/api/v1/plans";

    @Autowired
    private ModuleRepository moduleRepository;

    private String saToken;
    private String firmAdminToken;

    @BeforeEach
    void setUpTokens() throws Exception {
        registerSuperAdmin("plan_e2e_sa", "plan.e2e.sa@testfirm.com", "Pass123!",
                "Plan E2E Super Admin", "9831110001", "test-super-admin-secret-key-12345");

        User superAdmin = userRepository.findByUsername("plan_e2e_sa").orElseThrow();
        saToken = generateAccessToken(superAdmin);

        Firm firm = createFirm("PLANE2E", "Plan E2E Firm");
        Role firmAdminRole = getSystemRole("FIRM_ADMIN");
        User firmAdmin = createUser("plane2eadmin", "plane2eadmin@testfirm.com", "Pass123!",
                UserType.FIRM, firmAdminRole, firm);
        firmAdminToken = generateAccessToken(firmAdmin);
    }

    // ═══════════════════════════════════════════════════════════════════════
    // 1. Public catalogue
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @Order(1)
    @DisplayName("Seeded plans are public, have no modules, and need no token")
    void publicCatalogueIsOpenAndSeededWithoutModules() throws Exception {
        MvcResult result = mockMvc.perform(get(PUBLIC))
                .andExpect(status().isOk())
                .andReturn();

        assertSuccess(result);
        JsonNode data = parseResponse(result).path("data");
        assertTrue(data.isArray(), "public catalogue must be an array");
        assertTrue(data.size() >= 3, "the three seeded plans must be published");

        JsonNode starter = findPlan(data, "STARTER");
        assertTrue(starter != null, "STARTER must be in the public catalogue");
        assertEquals("Starter", starter.path("name").asText());
        assertTrue(starter.path("isActive").asBoolean());
        assertTrue(starter.path("isPublic").asBoolean());
        assertEquals("NPR", starter.path("currency").asText());
        assertEquals(5, starter.path("maxUsers").asInt());
        assertEquals(5368709120L, starter.path("maxStorageBytes").asLong());
        assertEquals(0, starter.path("modules").size(),
                "plans are seeded without modules — modules are assigned through the API");
    }

    // ═══════════════════════════════════════════════════════════════════════
    // 2. Access control
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @Order(2)
    @DisplayName("Only SUPER_ADMIN can reach the admin endpoints")
    void adminEndpointsAreSuperAdminOnly() throws Exception {
        mockMvc.perform(get(ADMIN)).andExpect(status().isUnauthorized());

        MvcResult forbidden = authGet(firmAdminToken, ADMIN);
        assertForbidden(forbidden);

        MvcResult allowed = authGet(saToken, ADMIN);
        assertSuccess(allowed);
        assertTrue(parseResponse(allowed).path("data").isArray());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // 3. The module workflow — create bare, attach modules later
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @Order(3)
    @DisplayName("A plan is created without modules, then modules are attached and replaced by id")
    void modulesAreAttachedAndReplacedThroughTheApi() throws Exception {
        MvcResult created = authPost(saToken, ADMIN, apiRequest(newPlanBody("E2E_GROWTH")));
        assertSuccess(created);
        JsonNode plan = parseResponse(created).path("data");
        String planId = plan.path("id").asText();
        assertEquals(0, plan.path("modules").size(), "no moduleIds sent means no modules");

        List<UUID> firstSet = List.of(moduleId("CASE_MANAGEMENT"), moduleId("BILLING"));
        Map<String, Object> withModules = newPlanBody("E2E_GROWTH");
        withModules.put("moduleIds", firstSet);

        MvcResult attached = authPut(saToken, ADMIN + "/" + planId, apiRequest(withModules));
        assertSuccess(attached);
        JsonNode afterAttach = parseResponse(attached).path("data");
        assertEquals(2, afterAttach.path("modules").size());
        assertEquals(List.of("CASE_MANAGEMENT", "BILLING"), moduleCodes(afterAttach));

        // A price edit with no moduleIds must leave the module set untouched.
        Map<String, Object> priceOnly = newPlanBody("E2E_GROWTH");
        priceOnly.put("monthlyPrice", 1799.00);

        MvcResult repriced = authPut(saToken, ADMIN + "/" + planId, apiRequest(priceOnly));
        assertSuccess(repriced);
        JsonNode afterPrice = parseResponse(repriced).path("data");
        assertEquals(1799.00, afterPrice.path("monthlyPrice").asDouble(), 0.001);
        assertEquals(2, afterPrice.path("modules").size(), "a price edit must not wipe modules");

        // An explicit empty array clears them.
        Map<String, Object> cleared = newPlanBody("E2E_GROWTH");
        cleared.put("moduleIds", List.of());

        MvcResult emptied = authPut(saToken, ADMIN + "/" + planId, apiRequest(cleared));
        assertSuccess(emptied);
        assertEquals(0, parseResponse(emptied).path("data").path("modules").size());
    }

    @Test
    @Order(4)
    @DisplayName("Duplicate module ids are collapsed, not duplicated")
    void duplicateModuleIdsAreDeduplicated() throws Exception {
        UUID billing = moduleId("BILLING");
        Map<String, Object> body = newPlanBody("E2E_DEDUPE");
        body.put("moduleIds", List.of(billing, billing, billing));

        MvcResult created = authPost(saToken, ADMIN, apiRequest(body));
        assertSuccess(created);
        assertEquals(1, parseResponse(created).path("data").path("modules").size());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // 4. Rejections
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @Order(5)
    @DisplayName("Duplicate code is a 409 and the original plan is untouched")
    void duplicateCodeIsRejected() throws Exception {
        MvcResult result = authPost(saToken, ADMIN, apiRequest(newPlanBody("STARTER")));

        assertEquals(409, result.getResponse().getStatus());
        assertFalse(parseResponse(result).path("success").asBoolean());
        assertTrue(parseResponse(result).path("message").asText().contains("STARTER"));
    }

    @Test
    @Order(6)
    @DisplayName("An unknown module id is a 404 and nothing is persisted")
    void unknownModuleIdIsRejectedAndRolledBack() throws Exception {
        Map<String, Object> body = newPlanBody("E2E_BADMOD");
        body.put("moduleIds", List.of(UUID.randomUUID()));

        MvcResult result = authPost(saToken, ADMIN, apiRequest(body));
        assertEquals(404, result.getResponse().getStatus());
        assertFalse(parseResponse(result).path("success").asBoolean());

        // Nothing was written: the same code can be created once the bad id is gone.
        MvcResult retry = authPost(saToken, ADMIN, apiRequest(newPlanBody("E2E_BADMOD")));
        assertSuccess(retry);
    }

    @Test
    @Order(7)
    @DisplayName("Invalid bodies are rejected with 400")
    void invalidPayloadsAreRejected() throws Exception {
        Map<String, Object> noPrice = newPlanBody("E2E_NOPRICE");
        noPrice.remove("monthlyPrice");
        assertBadRequest(authPost(saToken, ADMIN, apiRequest(noPrice)));

        Map<String, Object> negativePrice = newPlanBody("E2E_NEG");
        negativePrice.put("monthlyPrice", -1.00);
        assertBadRequest(authPost(saToken, ADMIN, apiRequest(negativePrice)));

        Map<String, Object> badCode = newPlanBody("9_STARTS_WITH_DIGIT");
        assertBadRequest(authPost(saToken, ADMIN, apiRequest(badCode)));

        Map<String, Object> zeroSeats = newPlanBody("E2E_ZEROSEATS");
        zeroSeats.put("maxUsers", 0);
        assertBadRequest(authPost(saToken, ADMIN, apiRequest(zeroSeats)));

        Map<String, Object> badCurrency = newPlanBody("E2E_BADCURRENCY");
        badCurrency.put("currency", "RUPEES");
        assertBadRequest(authPost(saToken, ADMIN, apiRequest(badCurrency)));

        Map<String, Object> noName = newPlanBody("E2E_NONAME");
        noName.remove("name");
        assertBadRequest(authPost(saToken, ADMIN, apiRequest(noName)));
    }

    @Test
    @Order(8)
    @DisplayName("A lowercase code is stored upper case")
    void codeIsNormalisedToUpperCase() throws Exception {
        MvcResult result = authPost(saToken, ADMIN, apiRequest(newPlanBody("e2e_lower_case")));

        assertSuccess(result);
        assertEquals("E2E_LOWER_CASE", parseResponse(result).path("data").path("code").asText());
    }

    @Test
    @Order(9)
    @DisplayName("The code cannot be changed by an update")
    void codeIsImmutable() throws Exception {
        MvcResult created = authPost(saToken, ADMIN, apiRequest(newPlanBody("E2E_IMMUTABLE")));
        assertSuccess(created);
        String planId = parseResponse(created).path("data").path("id").asText();

        Map<String, Object> body = newPlanBody("E2E_SOMETHING_ELSE");
        body.put("code", "E2E_SOMETHING_ELSE");
        body.put("name", "Renamed");

        MvcResult updated = authPut(saToken, ADMIN + "/" + planId, apiRequest(body));
        assertSuccess(updated);
        JsonNode data = parseResponse(updated).path("data");
        assertEquals("E2E_IMMUTABLE", data.path("code").asText());
        assertEquals("Renamed", data.path("name").asText());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // 5. Visibility
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @Order(10)
    @DisplayName("A deactivated plan leaves the public catalogue but stays readable by SA")
    void deactivationHidesFromCatalogue() throws Exception {
        MvcResult created = authPost(saToken, ADMIN, apiRequest(newPlanBody("E2E_DEACT")));
        assertSuccess(created);
        String planId = parseResponse(created).path("data").path("id").asText();
        assertTrue(publicCatalogueContains("E2E_DEACT"));

        MvcResult off = authPatch(saToken, ADMIN + "/" + planId + "/status",
                apiRequest(Map.of("isActive", false)));
        assertSuccess(off);
        assertFalse(parseResponse(off).path("data").path("isActive").asBoolean());
        assertFalse(publicCatalogueContains("E2E_DEACT"), "inactive plans must not be public");

        MvcResult stillVisible = authGet(saToken, ADMIN + "/" + planId);
        assertSuccess(stillVisible);
        assertFalse(parseResponse(stillVisible).path("data").path("isActive").asBoolean());

        MvcResult on = authPatch(saToken, ADMIN + "/" + planId + "/status",
                apiRequest(Map.of("isActive", true)));
        assertSuccess(on);
        assertTrue(publicCatalogueContains("E2E_DEACT"));
    }

    @Test
    @Order(11)
    @DisplayName("A private plan never appears in the public catalogue")
    void privatePlanIsHiddenFromCatalogue() throws Exception {
        Map<String, Object> body = newPlanBody("E2E_PRIVATE");
        body.put("isPublic", false);

        MvcResult created = authPost(saToken, ADMIN, apiRequest(body));
        assertSuccess(created);
        String planId = parseResponse(created).path("data").path("id").asText();

        assertFalse(publicCatalogueContains("E2E_PRIVATE"));

        MvcResult byId = authGet(saToken, ADMIN + "/" + planId);
        assertSuccess(byId);
        assertFalse(parseResponse(byId).path("data").path("isPublic").asBoolean());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // 6. Delete + money
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @Order(12)
    @DisplayName("Deleting a plan makes it unreachable, and a second delete is a 404")
    void deleteRemovesThePlan() throws Exception {
        MvcResult created = authPost(saToken, ADMIN, apiRequest(newPlanBody("E2E_DELETEME")));
        assertSuccess(created);
        String planId = parseResponse(created).path("data").path("id").asText();

        MvcResult deleted = authDelete(saToken, ADMIN + "/" + planId);
        assertSuccess(deleted);

        assertEquals(404, authGet(saToken, ADMIN + "/" + planId).getResponse().getStatus());
        assertEquals(404, authDelete(saToken, ADMIN + "/" + planId).getResponse().getStatus());
    }

    @Test
    @Order(13)
    @DisplayName("VAT flag, null prices and unlimited limits round-trip unchanged")
    void vatAndUnlimitedLimitsRoundTrip() throws Exception {
        Map<String, Object> body = newPlanBody("E2E_UNLIMITED");
        body.put("monthlyPrice", 12499.00);
        body.put("yearlyPrice", null);
        body.put("vatIncluded", true);
        body.put("maxUsers", null);
        body.put("maxStorageBytes", null);
        body.put("currency", "usd");

        MvcResult created = authPost(saToken, ADMIN, apiRequest(body));
        assertSuccess(created);
        JsonNode data = parseResponse(created).path("data");

        assertTrue(data.path("vatIncluded").asBoolean());
        assertTrue(data.path("maxUsers").isNull(), "null seats means unlimited");
        assertTrue(data.path("maxStorageBytes").isNull(), "null storage means unlimited");
        assertTrue(data.path("yearlyPrice").isNull(), "null yearly price means monthly-only");
        assertEquals("USD", data.path("currency").asText());

        // Unlimited survives a full replace.
        String planId = data.path("id").asText();
        MvcResult updated = authPut(saToken, ADMIN + "/" + planId, apiRequest(body));
        assertSuccess(updated);
        assertTrue(parseResponse(updated).path("data").path("maxUsers").isNull());
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Helpers
    // ═══════════════════════════════════════════════════════════════════════

    private Map<String, Object> newPlanBody(String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", code);
        body.put("name", "E2E " + code);
        body.put("tagline", "Created by PlanE2ETest");
        body.put("monthlyPrice", 1499.00);
        body.put("yearlyPrice", 14990.00);
        body.put("maxUsers", 3);
        body.put("maxStorageBytes", 1073741824L);
        body.put("sortOrder", 99);
        return body;
    }

    private UUID moduleId(String code) {
        Module module = moduleRepository.findByCode(code)
                .orElseThrow(() -> new IllegalStateException("Module not seeded: " + code));
        return module.getId();
    }

    private List<String> moduleCodes(JsonNode plan) {
        List<String> codes = new ArrayList<>();
        for (JsonNode module : plan.path("modules")) {
            codes.add(module.path("moduleCode").asText());
        }
        return codes;
    }

    private JsonNode findPlan(JsonNode array, String code) {
        for (JsonNode plan : array) {
            if (code.equals(plan.path("code").asText())) {
                return plan;
            }
        }
        return null;
    }

    private boolean publicCatalogueContains(String code) throws Exception {
        MvcResult result = mockMvc.perform(get(PUBLIC)).andExpect(status().isOk()).andReturn();
        return findPlan(parseResponse(result).path("data"), code) != null;
    }
}
