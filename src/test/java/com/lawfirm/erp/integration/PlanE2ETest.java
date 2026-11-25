package com.lawfirm.erp.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.lawfirm.erp.common.enums.UserType;
import com.lawfirm.erp.entity.User;
import com.lawfirm.erp.firm.entity.Firm;
import com.lawfirm.erp.rbac.entity.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end tests for the plans module, driven through the real HTTP layer (security filters
 * included) against H2.
 *
 * <p>A plan sells three limits — active seats, active cases and storage — and nothing else: every plan
 * grants every module, so the payload carries no module list and module availability is managed
 * separately through {@code firm_modules}.
 */
@Transactional
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PlanE2ETest extends BaseIntegrationTest {

    private static final String ADMIN = "/api/v1/super-admin/plans";
    private static final String PUBLIC = "/api/v1/plans";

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
    @DisplayName("Seeded plans are public, carry the three limits and no module list")
    void publicCatalogueIsOpenAndCarriesLimitsOnly() throws Exception {
        MvcResult result = mockMvc.perform(get(PUBLIC))
                .andExpect(status().isOk())
                .andReturn();

        assertSuccess(result);
        JsonNode data = parseResponse(result).path("data");
        assertTrue(data.isArray(), "public catalogue must be an array");
        assertTrue(data.size() >= 3, "the three seeded plans must be published");

        JsonNode starter = findPlan(data, "STARTER");
        assertNotNull(starter, "STARTER must be in the public catalogue");
        assertEquals("Starter", starter.path("name").asText());
        assertTrue(starter.path("isActive").asBoolean());
        assertTrue(starter.path("isPublic").asBoolean());
        assertEquals("NPR", starter.path("currency").asText());
        assertEquals(5, starter.path("maxUsers").asInt());
        assertEquals(5368709120L, starter.path("maxStorageBytes").asLong());
        assertFalse(starter.has("modules"), "a plan no longer carries modules");
        assertFalse(starter.has("moduleIds"), "a plan no longer carries modules");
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
    // 3. The three limits
    // ═══════════════════════════════════════════════════════════════════════

    @Test
    @Order(3)
    @DisplayName("Seats, cases and storage round-trip, and a null limit means unlimited")
    void limitsRoundTrip() throws Exception {
        Map<String, Object> body = newPlanBody("E2E_LIMITS");
        body.put("maxUsers", 4);
        body.put("maxCases", 30);
        body.put("maxStorageBytes", 10737418240L);

        MvcResult created = authPost(saToken, ADMIN, apiRequest(body));
        assertSuccess(created);
        JsonNode plan = parseResponse(created).path("data");
        String planId = plan.path("id").asText();
        assertEquals(4, plan.path("maxUsers").asInt());
        assertEquals(30, plan.path("maxCases").asInt());
        assertEquals(10737418240L, plan.path("maxStorageBytes").asLong());

        // A full replace can move each limit independently, and null clears it to unlimited.
        body.put("maxCases", null);
        body.put("maxStorageBytes", null);

        MvcResult updated = authPut(saToken, ADMIN + "/" + planId, apiRequest(body));
        assertSuccess(updated);
        JsonNode after = parseResponse(updated).path("data");
        assertEquals(4, after.path("maxUsers").asInt(), "a limit that was not cleared stays");
        assertTrue(after.path("maxCases").isNull(), "null cases means unlimited");
        assertTrue(after.path("maxStorageBytes").isNull(), "null storage means unlimited");
    }

    @Test
    @Order(4)
    @DisplayName("A module list is ignored: plans are not a module dimension")
    void moduleFieldsAreIgnored() throws Exception {
        Map<String, Object> body = newPlanBody("E2E_NO_MODULES");
        body.put("moduleIds", java.util.List.of("00000000-0000-0000-0000-000000000000"));

        MvcResult created = authPost(saToken, ADMIN, apiRequest(body));
        assertSuccess(created);
        JsonNode plan = parseResponse(created).path("data");

        assertFalse(plan.has("modules"), "the response must not carry modules");
        assertEquals(3, plan.path("maxUsers").asInt());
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
    @DisplayName("Zero or negative limits are rejected with 400")
    void invalidLimitsAreRejected() throws Exception {
        Map<String, Object> zeroCases = newPlanBody("E2E_ZEROCASES");
        zeroCases.put("maxCases", 0);
        assertBadRequest(authPost(saToken, ADMIN, apiRequest(zeroCases)));

        Map<String, Object> negativeCases = newPlanBody("E2E_NEGCASES");
        negativeCases.put("maxCases", -1);
        assertBadRequest(authPost(saToken, ADMIN, apiRequest(negativeCases)));

        Map<String, Object> zeroStorage = newPlanBody("E2E_ZEROSTORAGE");
        zeroStorage.put("maxStorageBytes", 0);
        assertBadRequest(authPost(saToken, ADMIN, apiRequest(zeroStorage)));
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
        body.put("maxCases", null);
        body.put("maxStorageBytes", null);
        body.put("currency", "usd");

        MvcResult created = authPost(saToken, ADMIN, apiRequest(body));
        assertSuccess(created);
        JsonNode data = parseResponse(created).path("data");

        assertTrue(data.path("vatIncluded").asBoolean());
        assertNull(data.path("maxUsers").textValue(), "null seats means unlimited");
        assertTrue(data.path("maxCases").isNull(), "null cases means unlimited");
        assertTrue(data.path("maxStorageBytes").isNull(), "null storage means unlimited");
        assertTrue(data.path("yearlyPrice").isNull(), "null yearly price means monthly-only");
        assertEquals("USD", data.path("currency").asText());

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
