package in.codefarm.optic.autoconfigure.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class OpticUiSecurityTest {

    @Nested
    @SpringBootTest(classes = SecuredApplication.class)
    @AutoConfigureMockMvc
    class LocalhostBehavesLikeRoleWhenSecurityIsPresent {

        @Autowired
        MockMvc mvc;

        @Test
        void anonymousIsRejectedEvenFromLoopback() throws Exception {
            mvc.perform(get("/optic")).andExpect(status().isUnauthorized());
            mvc.perform(get("/optic/assets/css/optic.css")).andExpect(status().isUnauthorized());
        }

        @Test
        void userWithoutRoleIsForbidden() throws Exception {
            mvc.perform(get("/optic").with(user("dev").roles("USER"))).andExpect(status().isForbidden());
        }

        @Test
        void userWithOpticRoleGetsIn() throws Exception {
            mvc.perform(get("/optic").with(user("ops").roles("OPTIC"))).andExpect(status().isOk());
            mvc.perform(get("/optic/endpoints").with(user("ops").roles("OPTIC")))
                    .andExpect(status().isOk());
        }

        @Test
        void applicationKeepsBootsDefaultSecurity() throws Exception {
            mvc.perform(get("/hello")).andExpect(status().isUnauthorized());
            mvc.perform(get("/hello").with(user("dev").roles("USER"))).andExpect(status().isOk());
        }
    }

    @Nested
    @SpringBootTest(
            classes = SecuredApplication.class,
            properties = {"optic.ui.access=ROLE", "optic.ui.role=OPS"})
    @AutoConfigureMockMvc
    class RoleWithCustomRole {

        @Autowired
        MockMvc mvc;

        @Test
        void requiresConfiguredRole() throws Exception {
            mvc.perform(get("/optic").with(user("ops").roles("OPTIC"))).andExpect(status().isForbidden());
            mvc.perform(get("/optic").with(user("ops").roles("OPS"))).andExpect(status().isOk());
        }
    }

    @Nested
    @SpringBootTest(classes = SecuredApplication.class, properties = "optic.ui.access=ANY")
    @AutoConfigureMockMvc
    class AnyLeavesProtectionToTheApplication {

        @Autowired
        MockMvc mvc;

        @Test
        void applicationChainDecides() throws Exception {
            mvc.perform(get("/optic")).andExpect(status().isUnauthorized());
            mvc.perform(get("/optic").with(user("dev").roles("USER"))).andExpect(status().isOk());
        }
    }

    @Nested
    @SpringBootTest(classes = SecuredApplication.class, properties = "optic.token=s3cret")
    @AutoConfigureMockMvc
    class ServicesSendDataWithoutLogin {

        @Autowired
        MockMvc mvc;

        @Test
        void theTokenDecidesAndNothingElse() throws Exception {
            // 400: past security and the token check, and only then is the body found to be broken.
            mvc.perform(ingest().header("Authorization", "Bearer s3cret"))
                    .andExpect(status().isBadRequest())
                    .andExpect(header().doesNotExist("Set-Cookie"));
            mvc.perform(ingest().header("Authorization", "Bearer wrong")).andExpect(status().isUnauthorized());
            mvc.perform(ingest().with(user("ops").roles("OPTIC"))).andExpect(status().isUnauthorized());
        }

        private static MockHttpServletRequestBuilder ingest() {
            return post("/optic/api/ingest")
                    .header("X-Optic-Protocol", "1")
                    .contentType("application/json")
                    .content("{}");
        }
    }
}
