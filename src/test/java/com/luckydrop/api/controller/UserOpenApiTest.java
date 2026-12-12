package com.luckydrop.api.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles({"local", "test"})
@AutoConfigureMockMvc
class UserOpenApiTest {
    @Autowired MockMvc mvc;

    @Test
    void userContractIsGenerated() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/user'].get").exists())
                .andExpect(jsonPath("$.paths['/user'].put").exists())
                .andExpect(jsonPath("$.components.schemas.UserInfo.properties.name.type", org.hamcrest.Matchers.containsInAnyOrder("string", "null")))
                .andExpect(jsonPath("$.components.schemas.UserInfo.properties.profileCompleted.type").value("boolean"))
                .andExpect(jsonPath("$.components.schemas.UserInfo.required", org.hamcrest.Matchers.hasItem("profileCompleted")));
    }
}
